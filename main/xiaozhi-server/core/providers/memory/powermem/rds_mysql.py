#!/usr/bin/env python
# -*- coding: UTF-8 -*-
"""
@file: rds_mysql.py
@desc: PowerMem 的阿里云 RDS MySQL (AliSQL) 存储后端。

在 PowerMem SDK 的工厂注册表中注册同名 provider "rds_mysql"，提供两类存储：
1. RdsMysqlVectorStore  —— 长期记忆向量存储（表结构与 OceanBase 后端的
   memories 表同构：id/embedding/document/metadata/user_id/... /fulltext_content，
   以便 DTS 迁入的历史数据可直接读写）。
2. RdsMysqlUserProfileStore —— 用户画像存储（user_profiles 表同构）。

向量检索使用 AliSQL 方言：VEC_FROMTEXT/VEC_DISTANCE(EUCLIDEAN)，
启用 hybrid_search 时叠加 ngram 全文召回，按与 OceanBase 后端一致的
RRF 融合语义合并（vector/fts 权重各 0.5，k=60），两路都在候选选择前
应用设备（user_id）过滤。

AliSQL 的向量索引（CREATE VECTOR INDEX / HNSW 扫描）要求会话隔离级别为
READ COMMITTED，本模块所有连接在建立时即设置该级别。

依赖 pymysql（同步驱动），通过 threading.Lock 保证单连接的线程安全；
PowerMem SDK 在 asyncio.to_thread 中调用同步方法，因此不需要原生异步。
"""

import json
import logging
import threading
from contextlib import contextmanager
from typing import Any, Dict, Iterator, List, Optional

import pymysql
from pydantic import field_validator
from pymysql.constants import ER
from pymysql.cursors import DictCursor

from powermem.storage.base import VectorStoreBase, OutputData
from powermem.storage.config.base import BaseVectorStoreConfig
from powermem.user_memory.storage.base import UserProfileStoreBase
from powermem.utils.utils import serialize_datetime, generate_snowflake_id, get_current_datetime

logger = logging.getLogger(__name__)

# 与 OceanBase 后端 memories 表一致的列集合（不含向量列本身）
_MEMORY_COLUMNS = (
    "id", "embedding", "document", "metadata", "user_id", "agent_id",
    "run_id", "actor_id", "hash", "created_at", "updated_at", "category",
    "fulltext_content",
)
_NON_VECTOR_COLUMNS = tuple(c for c in _MEMORY_COLUMNS if c != "embedding")


class RdsMysqlVectorStoreConfig(BaseVectorStoreConfig):
    """rds_mysql 向量存储的配置类（pydantic），注册进 SDK 注册表。

    字段名与 OceanBaseConfig 保持一致（host/port/user/password/db_name/
    collection_name/embedding_model_dims 等），使现有配置下发结构无需改动，
    只把 provider 换成 rds_mysql。
    """

    _provider_name = "rds_mysql"
    _class_path = "core.providers.memory.powermem.rds_mysql.RdsMysqlVectorStore"

    model_config = BaseVectorStoreConfig.model_config.copy()
    # 顶层允许 llm/intelligent_memory 等非连接字段透传（SDK 会把整个
    # vector_store.config 传进来），避免 pydantic 拒绝多余字段。
    model_config["extra"] = "allow"

    host: str = "127.0.0.1"
    port: str = "3306"
    user: str = "root"
    password: str = ""
    db_name: str = "powermem"
    # 向量距离度量：AliSQL 目前支持 EUCLIDEAN（l2），与源库 OceanBase 的
    # 默认 metric 一致；其余值在建索引时会被数据库拒绝。
    vidx_metric_type: str = "l2"
    # 是否启用向量+全文混合检索（对齐 OceanBase 后端 hybrid_search 语义）
    hybrid_search: bool = True
    # 全文索引 parser，AliSQL 使用内置 ngram（中文 2-gram 分词）
    fulltext_parser: str = "ngram"
    # RRF 融合参数（与 OceanBase 后端默认值一致）
    vector_weight: float = 0.5
    fts_weight: float = 0.5
    # 连接池外的附加 MySQL 连接参数（charset 等由本模块固定）
    connect_args: Optional[Dict[str, Any]] = None

    @field_validator("port", mode="before")
    @classmethod
    def _coerce_port_to_str(cls, value: Any) -> Any:
        """允许端口以数字下发（与 SDK 的 OceanBase 配置保持一致）。

        配置中心 ai_model_config.config_json 里的 port 常写成数字 13306，
        而 pydantic v2 默认不会把 int 隐式转成 str，直接报校验失败导致
        PowerMem 初始化不成功、记忆功能整体不可用。这里在校验前统一转字符串。
        """
        if isinstance(value, int):
            return str(value)
        return value


class RdsMysqlUserProfileStoreConfig:
    """占位：画像存储不需要 pydantic 配置，直接由 UserMemory 以 dict 构造。"""


class _MysqlConnection:
    """pymysql 连接包装：建连即设置 READ COMMITTED（向量索引要求），加锁串行化访问。

    AliSQL 的向量索引（HNSW）在非 READ COMMITTED 隔离级别下会直接报错
    (ER_NOT_SUPPORTED_YET)，因此这里在建连时统一设置会话级隔离级别，
    覆盖 MySQL 默认的 REPEATABLE-READ。断线重连（含 ping 触发的重连）
    同样要保持该级别，否则长连接在一次网络闪断后就会退化为不可用。
    """

    def __init__(self, host: str, port, user: str, password: str, db_name: str,
                 connect_args: Optional[Dict[str, Any]] = None):
        # 端口转 str：yaml 里纯数字端口会被解析成 int，pymysql 两种都接受，
        # 但统一成 str 便于拼接日志。
        self._params = {
            "host": host,
            "port": int(port),
            "user": user,
            "password": str(password) if password is not None else "",
            "database": db_name,
            "charset": "utf8mb4",
            "autocommit": True,
            "cursorclass": DictCursor,
            # 隔离级别必须钉在连接参数上，原因是 execute() 里的
            # ping(reconnect=True) 走的是 pymysql 自己的 Connection.connect()，
            # 不会经过本模块的 _connect()，重连后会话会退回 MySQL 默认的
            # REPEATABLE-READ，随后所有向量查询报 ER_NOT_SUPPORTED_YET。
            # init_command 由 pymysql 在每次建连（含重连）时重放。
            "init_command": "SET SESSION TRANSACTION ISOLATION LEVEL READ COMMITTED",
        }
        if connect_args:
            # 只允许覆盖安全字段，不允许覆盖 cursorclass/autocommit
            for key in ("connect_timeout", "read_timeout", "write_timeout", "ssl"):
                if key in connect_args:
                    self._params[key] = connect_args[key]
        self._lock = threading.RLock()
        self._conn = self._connect()

    def _connect(self):
        conn = pymysql.connect(**self._params)
        # 双保险：init_command 已在建连时设置过一次，这里再显式确认一次，
        # 避免驱动行为变化（例如未来版本不再重放 init_command）时静默退化。
        with conn.cursor() as cur:
            cur.execute("SET SESSION TRANSACTION ISOLATION LEVEL READ COMMITTED")
        return conn

    def execute(self, sql: str, params: Optional[tuple] = None):
        """执行语句并返回 cursor（DictCursor）。调用方负责读取结果。

        连接断开时自动重连一次；读写都持锁串行化，保证
        PowerMem 后台线程池并发调用时的线程安全。
        """
        with self._lock:
            try:
                if not self._conn.open:
                    self._conn.ping(reconnect=True)
            except Exception:
                self._conn = self._connect()
            try:
                cur = self._conn.cursor()
                cur.execute(sql, params or ())
                return cur
            except (pymysql.err.OperationalError, pymysql.err.InterfaceError):
                # 网络类错误：重连后重试一次（幂等的 SELECT/事务外 DML）
                self._conn = self._connect()
                cur = self._conn.cursor()
                cur.execute(sql, params or ())
                return cur

    @contextmanager
    def repeatable_read_transaction(self) -> Iterator[DictCursor]:
        """固定连接执行画像写入事务，锁定读和写入必须在同一数据库会话内。"""
        with self._lock:
            conn = self._conn
            conn.ping(reconnect=True)
            try:
                with conn.cursor() as cur:
                    # 仅下一事务使用 REPEATABLE READ，保留会话的 READ COMMITTED 默认值。
                    cur.execute("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ")
                    conn.begin()
                    yield cur
                conn.commit()
            except BaseException:
                # 事务中的单条语句不能走 execute() 的自动重连重试，否则会丢失锁。
                try:
                    conn.rollback()
                except pymysql.MySQLError:
                    self.close()
                raise

    def close(self):
        with self._lock:
            try:
                self._conn.close()
            except Exception:
                pass


def _vec_text(vector: List[float]) -> str:
    """向量转 AliSQL VEC_FROMTEXT 的字符串格式 '[1.0, 2.0, ...]'。"""
    return "[" + ", ".join(repr(float(v)) for v in vector) + "]"


def _l2_to_similarity(distance: Optional[float]) -> float:
    """把 L2 距离转换为 0-1 相似度分数（与 OceanBase 后端口径一致：1/(1+d)）。

    PowerMem 的上层把 score 当作"越高越相关"处理，纯向量检索时
    质量分与相似度分数相同，因此沿用 OceanBase 后端的转换公式。
    """
    if distance is None:
        return 0.0
    return 1.0 / (1.0 + float(distance))


class RdsMysqlVectorStore(VectorStoreBase):
    """PowerMem 向量存储的 AliSQL/RDS MySQL 实现。

    表结构沿用 OceanBase 后端的 memories 表（见 _create_table），应用以
    已有 Snowflake ID 与 user_id 读写 DTS 迁入的历史记录。
    """

    def __init__(
        self,
        collection_name: str = "memories",
        host: str = "127.0.0.1",
        port: str = "3306",
        user: str = "root",
        password: str = "",
        db_name: str = "powermem",
        embedding_model_dims: Optional[int] = None,
        vidx_metric_type: str = "l2",
        hybrid_search: bool = True,
        fulltext_parser: str = "ngram",
        vector_weight: float = 0.5,
        fts_weight: float = 0.5,
        connect_args: Optional[Dict[str, Any]] = None,
        **kwargs,
    ):
        self.collection_name = collection_name
        self.embedding_model_dims = int(embedding_model_dims) if embedding_model_dims else None
        self.vidx_metric_type = vidx_metric_type.lower()
        self.hybrid_search = hybrid_search
        self.fulltext_parser = fulltext_parser
        self.vector_weight = vector_weight
        self.fts_weight = fts_weight

        if self.vidx_metric_type not in ("l2", "euclidean"):
            # AliSQL 当前只支持 EUCLIDEAN；cosine/inner_product 需在上层
            # 用归一化向量 + l2 等价实现，这里直接拒绝避免静默语义漂移。
            raise ValueError(
                f"rds_mysql 只支持 l2/euclidean 距离度量，当前配置: {self.vidx_metric_type}"
            )
        if self.fulltext_parser != "ngram":
            raise ValueError(
                f"rds_mysql 全文检索仅支持 ngram parser，当前配置: {self.fulltext_parser}"
            )

        self.connection_args = {
            "host": host,
            "port": port,
            "user": user,
            "password": password,
            "db_name": db_name,
        }
        self._conn = _MysqlConnection(host, port, user, password, db_name, connect_args)
        # 连接即建表（不存在时）；已存在则校验维度后沿用
        self._create_table()

    # ------------------------------------------------------------------
    # 表结构
    # ------------------------------------------------------------------

    def _table_exists(self) -> bool:
        cur = self._conn.execute("SHOW TABLES LIKE %s", (self.collection_name,))
        return cur.fetchone() is not None

    def _create_table(self):
        """建表/校验。沿用 OceanBase memories 表结构，向量索引用 AliSQL 方言。"""
        if not self._table_exists():
            if not self.embedding_model_dims:
                raise ValueError(
                    "rds_mysql 需要配置 embedding_model_dims 才能创建 memories 表"
                )
            # 列结构与 OceanBase 后端一一对应，DTS 迁入数据可直接读写。
            # 向量索引 HNSW + 全文索引 ngram 均在 CREATE TABLE 中定义。
            sql = (
                f"CREATE TABLE `{self.collection_name}` ("
                "`id` BIGINT NOT NULL, "
                f"`embedding` VECTOR({self.embedding_model_dims}) DEFAULT NULL, "
                "`document` LONGTEXT, "
                "`metadata` JSON DEFAULT NULL, "
                "`user_id` VARCHAR(128) DEFAULT NULL, "
                "`agent_id` VARCHAR(128) DEFAULT NULL, "
                "`run_id` VARCHAR(128) DEFAULT NULL, "
                "`actor_id` VARCHAR(128) DEFAULT NULL, "
                "`hash` VARCHAR(32) DEFAULT NULL, "
                "`created_at` VARCHAR(128) DEFAULT NULL, "
                "`updated_at` VARCHAR(128) DEFAULT NULL, "
                "`category` VARCHAR(64) DEFAULT NULL, "
                "`fulltext_content` LONGTEXT, "
                "PRIMARY KEY (`id`)"
            )
            if self.hybrid_search:
                sql += (
                    ", FULLTEXT INDEX `fulltext_index_for_col_text` "
                    f"(`fulltext_content`) WITH PARSER {self.fulltext_parser}"
                )
            sql += (
                ", VECTOR KEY `vidx` (`embedding`) M=6 "
                "DISTANCE=EUCLIDEAN) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4"
            )
            self._conn.execute(sql)
            logger.info("已创建 RDS MySQL 记忆表 %s (dims=%s)", self.collection_name,
                        self.embedding_model_dims)
        else:
            # 已存在（DTS 迁入或前次启动创建）：校验向量维度一致
            existing_dim = self._existing_vector_dimension()
            if existing_dim is not None and self.embedding_model_dims is not None \
                    and existing_dim != self.embedding_model_dims:
                raise ValueError(
                    f"向量维度不匹配：表 {self.collection_name} 现有 VECTOR({existing_dim})，"
                    f"配置要求 {self.embedding_model_dims}"
                )
            # 确保全文/向量索引存在（DTS 迁入的表通常只迁数据和普通索引）
            if self.hybrid_search:
                self._ensure_fulltext_index()
            self._ensure_vector_index()
            logger.info("沿用已存在的记忆表 %s", self.collection_name)

    def _existing_vector_dimension(self) -> Optional[int]:
        cur = self._conn.execute(f"DESCRIBE `{self.collection_name}`")
        for row in cur.fetchall():
            if row["Field"] == "embedding":
                # DESC 输出形如 vector(1024)（低版本客户端显示 varbinary）
                col_type = str(row["Type"])
                if col_type.startswith("vector("):
                    return int(col_type[7:-1])
                return None
        return None

    def _ensure_fulltext_index(self):
        cur = self._conn.execute(f"SHOW INDEX FROM `{self.collection_name}`")
        indexes = cur.fetchall()
        has_ft = any(str(i.get("Key_name", "")) == "fulltext_index_for_col_text"
                     for i in indexes)
        if not has_ft:
            try:
                self._conn.execute(
                    f"ALTER TABLE `{self.collection_name}` ADD FULLTEXT INDEX "
                    f"`fulltext_index_for_col_text` (`fulltext_content`) "
                    f"WITH PARSER {self.fulltext_parser}"
                )
                logger.info("已补建全文索引 fulltext_index_for_col_text")
            except Exception as e:
                # 全文索引缺失只影响混合检索，不阻断启动
                logger.warning("补建全文索引失败（继续以纯向量检索运行）: %s", e)

    def _ensure_vector_index(self):
        """给存量表补建 HNSW 向量索引（DTS 迁入时向量索引不会随迁）。

        查询用显式距离函数 VEC_DISTANCE_EUCLIDEAN，没有索引也能出结果，
        但带索引时优化器才能走 hnsw_index_scan（ORDER BY 距离 LIMIT N）。
        索引缺失只影响性能不阻断功能，失败降级为警告。
        建向量索引须 READ COMMITTED，连接层已统一设置。

        判存在用 SHOW CREATE TABLE：AliSQL 的向量索引不出现在
        SHOW INDEX / information_schema.statistics 里，只体现在建表 DDL
        的 "VECTOR KEY `vidx`" 片段（官方客户端 SHOW CREATE 才可见）。
        """
        cur = self._conn.execute(f"SHOW CREATE TABLE `{self.collection_name}`")
        row = cur.fetchone()
        create_ddl = str(list(row.values())[1]) if row else ""
        if "VECTOR KEY" in create_ddl:
            return
        try:
            self._conn.execute(
                f"ALTER TABLE `{self.collection_name}` ADD VECTOR INDEX `vidx` "
                "(`embedding`) DISTANCE EUCLIDEAN"
            )
            logger.info("已补建向量索引 vidx（HNSW，EUCLIDEAN）")
        except Exception as e:
            # 索引缺失只影响检索性能（走全表精确距离），不阻断功能
            logger.warning(
                "补建向量索引失败（查询仍可用精确距离计算，性能走全表扫描）: %s", e
            )

    # ------------------------------------------------------------------
    # PowerMem VectorStoreBase 接口
    # ------------------------------------------------------------------

    def create_col(self, name, vector_size: Optional[int] = None, distance: str = "l2"):
        """StorageAdapter 首次插入前会调用 create_col(collection, len(vector), "cosine")。

        OceanBase 后端以 cosine 调用但实际使用自身 metric；AliSQL 只有
        EUCLIDEAN 一种度量，这里仅记录维度后重建表（表已存在则跳过建表）。
        """
        if vector_size:
            self.embedding_model_dims = int(vector_size)
        self.collection_name = name or self.collection_name
        self._create_table()

    def insert(self, vectors: List[List[float]], payloads=None, ids=None) -> List[int]:
        """插入记忆，返回生成的 Snowflake ID（与 OceanBase 后端一致，ids 参数忽略）。"""
        if not vectors:
            return []
        if payloads is None:
            payloads = [{} for _ in vectors]
        generated_ids = [generate_snowflake_id() for _ in vectors]

        rows = []
        for vector, payload, vector_id in zip(vectors, payloads, generated_ids):
            rows.append((
                vector_id,
                _vec_text(vector),
                payload.get("data") or payload.get("content") or "",
                json.dumps(serialize_datetime(payload.get("metadata") or {}),
                           ensure_ascii=False),
                payload.get("user_id", ""),
                payload.get("agent_id", ""),
                payload.get("run_id", ""),
                payload.get("actor_id", ""),
                payload.get("hash", ""),
                serialize_datetime(payload.get("created_at", "")) or "",
                serialize_datetime(payload.get("updated_at", "")) or "",
                payload.get("category") or payload.get("type") or "",
                payload.get("fulltext_content") or payload.get("data")
                or payload.get("content") or "",
            ))

        sql = (
            f"INSERT INTO `{self.collection_name}` "
            "(id, embedding, document, metadata, user_id, agent_id, run_id, actor_id, "
            "hash, created_at, updated_at, category, fulltext_content) "
            "VALUES (%s, VEC_FROMTEXT(%s), %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)"
        )
        for row in rows:
            self._conn.execute(sql, row)
        logger.debug("已插入 %d 条记忆，Snowflake IDs: %s", len(rows), generated_ids)
        return generated_ids

    def search(self, query: str, vectors: List[List[float]], limit: int = 5,
               filters: Optional[Dict] = None,
               sparse_embedding=None, threshold=None) -> list:
        """检索：数据库层带设备过滤，候选合并后按融合分排序。

        - 混合模式：向量路（VEC_DISTANCE + WHERE 过滤）与全文路
          （MATCH...AGAINST + WHERE 过滤）各取 limit 条，RRF 融合。
        - 纯向量模式：只走向量路。
        sparse_embedding 参数仅为接口兼容（rds_mysql 不支持稀疏向量）。
        """
        query_vector = self._extract_query_vector(vectors)
        if query_vector is None:
            logger.warning("search 收到无效向量格式，返回空结果")
            return []

        if self.hybrid_search and query and query.strip():
            return self._hybrid_search(query, query_vector, limit, filters)
        return self._vector_search(query, query_vector, limit, filters)

    @staticmethod
    def _extract_query_vector(vectors):
        """兼容单向量（list[float]）与向量列表（list[list[float]]）两种入参。"""
        if not vectors:
            return None
        if isinstance(vectors[0], (int, float)):
            return vectors
        if isinstance(vectors[0], list):
            return vectors[0]
        return None

    def _build_where(self, filters: Optional[Dict], params: list) -> str:
        """把 PowerMem 过滤条件编译成 SQL WHERE 片段（只支持简单等值过滤）。

        StorageAdapter 传入的 filters 主要是 user_id/agent_id/run_id 等作用域
        字段；复杂数值比较运算符是 OceanBase 专有能力，rds_mysql 明确不支持，
        碰到 dict 值直接抛错，避免静默丢弃过滤条件。
        """
        if not filters:
            return ""
        conds = []
        for key, value in filters.items():
            if isinstance(value, dict):
                raise ValueError(
                    f"rds_mysql 不支持比较运算符过滤: {key}={value}"
                )
            col = key if key in _NON_VECTOR_COLUMNS else None
            if col is None:
                # 未知列走 metadata JSON 路径
                conds.append(f"JSON_UNQUOTE(JSON_EXTRACT(`metadata`, '$.{key}')) = %s")
            else:
                conds.append(f"`{col}` = %s")
            params.append(value)
        return " WHERE " + " AND ".join(conds) if conds else ""

    def _row_to_output(self, row: Dict[str, Any], score: float) -> OutputData:
        """把查询行转成 PowerMem 统一的 OutputData（payload 结构对齐 OceanBase 后端）。"""
        metadata = row.get("metadata")
        if isinstance(metadata, str):
            try:
                metadata = json.loads(metadata)
            except (json.JSONDecodeError, TypeError):
                metadata = {}
        if not isinstance(metadata, dict):
            metadata = metadata or {}

        payload = {
            "data": row.get("document") or "",
            "user_id": row.get("user_id"),
            "agent_id": row.get("agent_id"),
            "run_id": row.get("run_id"),
            "actor_id": row.get("actor_id"),
            "hash": row.get("hash"),
            "created_at": row.get("created_at"),
            "updated_at": row.get("updated_at"),
            "category": row.get("category"),
            # 用户自定义 metadata 作为嵌套结构保留（OceanBase 后端同构）
            "metadata": metadata,
        }
        return OutputData(id=row.get("id"), score=score, payload=payload)

    _SELECT_COLUMNS = (
        "`id`, `document`, `metadata`, `user_id`, `agent_id`, `run_id`, "
        "`actor_id`, `hash`, `created_at`, `updated_at`, `category`"
    )

    def _vector_search(self, query: str, query_vector: List[float], limit: int,
                       filters: Optional[Dict]) -> list:
        """纯向量检索：VEC_DISTANCE_EUCLIDEAN 精确距离 + 设备过滤，距离升序取 Top K。

        显式距离函数不依赖列上的向量索引——DTS 迁入的存量表可能只有数据
        没有索引，两参数的 VEC_DISTANCE 在这种表上会报 "index is not found"
        （它要从索引读距离类型）。带索引时优化器仍可用 HNSW 加速。
        """
        params = [_vec_text(query_vector)]
        where = self._build_where(filters, params)
        sql = (
            f"SELECT {self._SELECT_COLUMNS}, "
            f"VEC_DISTANCE_EUCLIDEAN(`embedding`, VEC_FROMTEXT(%s)) AS `distance` "
            f"FROM `{self.collection_name}`{where} "
            "ORDER BY `distance` ASC LIMIT %s"
        )
        params.append(limit)
        cur = self._conn.execute(sql, tuple(params))
        results = []
        for row in cur.fetchall():
            similarity = _l2_to_similarity(row.get("distance"))
            out = self._row_to_output(row, similarity)
            out.payload["_vector_similarity"] = similarity
            out.payload["_quality_score"] = similarity
            results.append(out)
        return results

    def _fulltext_search(self, query: str, limit: int,
                         filters: Optional[Dict]) -> list:
        """ngram 全文检索：MATCH...AGAINST + 设备过滤，按相关度降序。"""
        if not query or not query.strip():
            return []
        params = [query]
        where = self._build_where(filters, params)
        # MATCH 条件放进 WHERE 使全文索引参与过滤，score 列用于排序
        match_pred = "MATCH(`fulltext_content`) AGAINST(%s IN NATURAL LANGUAGE MODE)"
        sql = (
            f"SELECT {self._SELECT_COLUMNS}, {match_pred} AS `score` "
            f"FROM `{self.collection_name}`"
        )
        if where:
            sql += f"{where} AND {match_pred}"
            params.append(query)
        else:
            sql += f" WHERE {match_pred}"
            params.append(query)
        sql += " ORDER BY `score` DESC LIMIT %s"
        params.append(limit)
        try:
            cur = self._conn.execute(sql, tuple(params))
            rows = cur.fetchall()
        except Exception as e:
            # 全文路失败不阻断检索：退化为 LIKE 召回（与 OceanBase 后端一致）
            logger.warning("全文检索失败，退化为 LIKE: %s", e)
            return self._like_search(query, limit, filters)
        results = []
        for row in rows:
            fts_score = float(row.get("score") or 0.0)
            out = self._row_to_output(row, fts_score)
            out.payload["_fts_score"] = fts_score
            results.append(out)
        return results

    def _like_search(self, query: str, limit: int, filters: Optional[Dict]) -> list:
        """全文索引不可用时的兜底：LIKE 子串匹配，score 固定 1.0。"""
        params: list = []
        where = self._build_where(filters, params)
        where = f"{where} AND" if where else " WHERE"
        sql = (
            f"SELECT {self._SELECT_COLUMNS}, 1.0 AS `score` "
            f"FROM `{self.collection_name}`{where} `fulltext_content` LIKE %s "
            "ORDER BY `id` DESC LIMIT %s"
        )
        # 设备过滤的占位符排在 LIKE 前面，参数按 SQL 顺序追加。
        params.extend((f"%{query}%", limit))
        cur = self._conn.execute(sql, tuple(params))
        results = []
        for row in cur.fetchall():
            out = self._row_to_output(row, 1.0)
            out.payload["_fts_score"] = 1.0
            results.append(out)
        return results

    def _hybrid_search(self, query: str, query_vector: List[float], limit: int,
                       filters: Optional[Dict]) -> list:
        """混合检索：向量 + 全文两路召回后按 RRF 融合（对齐 OceanBase 后端语义）。

        两路各自先在数据库层应用设备过滤再取候选；融合使用与
        OceanBaseVectorStore 相同的 RRF 公式（k=60，权重自适应归一化）。
        """
        k = 60
        vector_results = self._vector_search(query, query_vector, limit, filters)
        fts_results = self._fulltext_search(query, limit, filters)

        vector_w = self.vector_weight if self.vector_weight is not None else 0.0
        fts_w = self.fts_weight if self.fts_weight is not None else 0.0

        # 文档 -> 融合数据。与 OceanBase 后端一致：按各路排名计 RRF 分，
        # 再按文档实际参与的路数做权重自适应归一化，避免两路命中与
        # 单路命中的文档之间分数不公平。
        all_docs: Dict[Any, Dict[str, Any]] = {}
        for rank, result in enumerate(vector_results, 1):
            all_docs[result.id] = {
                "result": result, "vector_rank": rank, "fts_rank": None,
                "rrf": vector_w * (1.0 / (k + rank)),
            }
        for rank, result in enumerate(fts_results, 1):
            fts_rrf = fts_w * (1.0 / (k + rank))
            if result.id in all_docs:
                all_docs[result.id]["fts_rank"] = rank
                all_docs[result.id]["rrf"] += fts_rrf
            else:
                all_docs[result.id] = {
                    "result": result, "vector_rank": None, "fts_rank": rank,
                    "rrf": fts_rrf,
                }

        final = []
        for doc in all_docs.values():
            result = doc["result"]
            # 每条参与路径的 (权重, 该路排名, 该路原始相似度)
            paths = []
            if doc["vector_rank"] is not None:
                paths.append((vector_w, doc["vector_rank"],
                              result.payload.get("_vector_similarity")))
            if doc["fts_rank"] is not None:
                paths.append((fts_w, doc["fts_rank"],
                              result.payload.get("_fts_score")))
            total_w = sum(w for w, _, _ in paths)
            if total_w > 0:
                # 自适应归一化：按文档实际参与的路数重算 RRF 分
                # （与 OceanBase 后端 _normalize_weights_adaptively 语义一致）
                doc["rrf"] = sum((w / total_w) * (1.0 / (k + r))
                                 for w, r, _ in paths)
                # 质量分：参与路径的相似度加权平均（供上层 threshold 过滤）
                quality = max(0.0, min(1.0, sum(
                    (w / total_w) * float(s or 0.0) for w, _, s in paths)))
            else:
                quality = 0.0
            result.payload["_quality_score"] = quality
            result.payload["_fusion_score"] = doc["rrf"]
            result.payload["_fusion_info"] = {
                "vector_rank": doc["vector_rank"], "fts_rank": doc["fts_rank"],
                "fusion_method": "rrf", "vector_weight": vector_w,
                "fts_weight": fts_w,
            }
            result.score = doc["rrf"]
            final.append(result)

        final.sort(key=lambda r: (-r.score, r.id if r.id is not None else 0))
        return final[:limit]

    def get(self, vector_id: int):
        """按主键读取记忆（含向量文本形式）。"""
        cur = self._conn.execute(
            f"SELECT {self._SELECT_COLUMNS}, VECTOR_TO_STRING(`embedding`) AS `embedding_text` "
            f"FROM `{self.collection_name}` WHERE `id` = %s",
            (vector_id,),
        )
        row = cur.fetchone()
        if not row:
            return None
        out = self._row_to_output(row, 0.0)
        # 存回向量文本，供 update 时原样写回（本实现 update 全量重建向量）
        out.payload["_embedding_text"] = row.get("embedding_text")
        return out

    def update(self, vector_id: int, vector=None, payload: Optional[Dict] = None):
        """按主键更新。payload 合并语义与 OceanBase 后端一致（全量覆盖列值）。"""
        cur = self._conn.execute(
            f"SELECT `document`, `metadata`, `user_id`, `agent_id`, `run_id`, "
            f"`actor_id`, `hash`, `created_at`, `updated_at`, `category`, "
            f"VECTOR_TO_STRING(`embedding`) AS `embedding_text` "
            f"FROM `{self.collection_name}` WHERE `id` = %s",
            (vector_id,),
        )
        existing = cur.fetchone()
        if not existing:
            logger.warning("更新目标不存在: id=%s", vector_id)
            return

        if payload is None:
            payload = {}

        merged = {
            "data": payload.get("data") or existing["document"] or "",
            "metadata": payload.get("metadata") if "metadata" in payload
            else (existing.get("metadata") if isinstance(existing.get("metadata"), dict) else {}),
            "user_id": payload.get("user_id", existing.get("user_id") or ""),
            "agent_id": payload.get("agent_id", existing.get("agent_id") or ""),
            "run_id": payload.get("run_id", existing.get("run_id") or ""),
            "actor_id": payload.get("actor_id", existing.get("actor_id") or ""),
            "hash": payload.get("hash", existing.get("hash") or ""),
            "created_at": payload.get("created_at", existing.get("created_at") or ""),
            "updated_at": payload.get("updated_at") or
            serialize_datetime(get_current_datetime()),
            "category": payload.get("category", existing.get("category") or ""),
            "fulltext_content": payload.get("fulltext_content")
            or payload.get("data") or existing["document"] or "",
        }

        # 向量：优先用新向量；否则回写存量向量（幂等）
        if vector is not None:
            vec_param = _vec_text(vector)
            vec_sql = "VEC_FROMTEXT(%s)"
        else:
            vec_param = existing.get("embedding_text") or "[]"
            vec_sql = "VEC_FROMTEXT(%s)"

        sql = (
            f"UPDATE `{self.collection_name}` SET "
            f"`embedding` = {vec_sql}, `document` = %s, `metadata` = %s, "
            "`user_id` = %s, `agent_id` = %s, `run_id` = %s, `actor_id` = %s, "
            "`hash` = %s, `created_at` = %s, `updated_at` = %s, `category` = %s, "
            "`fulltext_content` = %s WHERE `id` = %s"
        )
        params = (
            vec_param,
            merged["data"],
            json.dumps(serialize_datetime(merged["metadata"] or {}), ensure_ascii=False),
            merged["user_id"], merged["agent_id"], merged["run_id"], merged["actor_id"],
            merged["hash"], merged["created_at"], merged["updated_at"], merged["category"],
            merged["fulltext_content"],
            vector_id,
        )
        self._conn.execute(sql, params)
        logger.debug("已更新记忆 id=%s", vector_id)

    def delete(self, vector_id: int):
        """按主键删除。"""
        self._conn.execute(
            f"DELETE FROM `{self.collection_name}` WHERE `id` = %s", (vector_id,)
        )
        logger.debug("已删除记忆 id=%s", vector_id)

    def list_cols(self):
        """列出库中全部表名。"""
        cur = self._conn.execute("SHOW TABLES")
        return [list(row.values())[0] for row in cur.fetchall()]

    def delete_col(self):
        """删除记忆表。"""
        self._conn.execute(f"DROP TABLE IF EXISTS `{self.collection_name}`")

    def col_info(self):
        """返回表结构信息。"""
        if not self._table_exists():
            return None
        cur = self._conn.execute(f"DESCRIBE `{self.collection_name}`")
        columns = [{"name": r["Field"], "type": str(r["Type"])} for r in cur.fetchall()]
        return {
            "name": self.collection_name,
            "columns": columns,
            "index_type": "HNSW",
            "metric_type": "euclidean",
        }

    def list(self, filters: Optional[Dict] = None, limit: Optional[int] = None,
             offset: Optional[int] = None, order_by: Optional[str] = None,
             order: str = "desc"):
        """列记忆（过滤/分页/排序）。返回 [list] 包装以兼容 OceanBase 格式。"""
        params: list = []
        where = self._build_where(filters, params)
        order_col = order_by if order_by in _NON_VECTOR_COLUMNS else "id"
        direction = "DESC" if str(order).lower() == "desc" else "ASC"
        sql = f"SELECT {self._SELECT_COLUMNS} FROM `{self.collection_name}`{where} "
        sql += f"ORDER BY `{order_col}` {direction} "
        if limit is not None:
            sql += "LIMIT %s "
            params.append(int(limit))
        if offset is not None:
            sql += "OFFSET %s"
            params.append(int(offset))
        cur = self._conn.execute(sql, tuple(params))
        rows = cur.fetchall()
        # OceanBase 后端返回 [memories]（双层列表），StorageAdapter 依赖该格式
        return [[self._row_to_output(row, 0.0) for row in rows]]

    def count(self, filters: Optional[Dict] = None) -> int:
        """按过滤条件计数。"""
        params: list = []
        where = self._build_where(filters, params)
        cur = self._conn.execute(
            f"SELECT COUNT(*) AS cnt FROM `{self.collection_name}`{where}",
            tuple(params),
        )
        row = cur.fetchone()
        return int(row["cnt"]) if row else 0

    def reset(self):
        """删表重建（保持当前维度配置）。"""
        self.delete_col()
        self._create_table()

    def get_statistics(self, filters: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
        """统计信息（与 OceanBase 后端同结构的简化版）。"""
        params: list = []
        where = self._build_where(filters, params)
        stats = {
            "total_memories": 0, "by_type": {}, "avg_importance": 0.0,
            "top_accessed": [], "growth_trend": {}, "age_distribution": {},
        }
        cur = self._conn.execute(
            f"SELECT COUNT(*) AS cnt FROM `{self.collection_name}`{where}",
            tuple(params),
        )
        row = cur.fetchone()
        stats["total_memories"] = int(row["cnt"]) if row else 0
        return stats

    def get_unique_users(self) -> List[str]:
        """去重列出全部 user_id（设备隔离验证用）。"""
        cur = self._conn.execute(
            f"SELECT DISTINCT `user_id` FROM `{self.collection_name}` "
            "WHERE `user_id` IS NOT NULL"
        )
        return [str(r["user_id"]) for r in cur.fetchall()]

    def execute_sql(self, sql: str, params: Optional[Dict[str, Any]] = None):
        """执行裸 SQL（迁移管理器用），返回 dict 行列表。"""
        cur = self._conn.execute(sql, tuple(params.values()) if params else None)
        try:
            return list(cur.fetchall())
        except Exception:
            return []


class RdsMysqlUserProfileStore(UserProfileStoreBase):
    """用户画像存储的 AliSQL/RDS MySQL 实现。

    表结构与 OceanBase 后端 user_profiles 表同构：
    id(BIGINT, Snowflake) / user_id / profile_content(LONGTEXT) /
    topics(JSON) / created_at / updated_at(VARCHAR(128), ISO 字符串)。
    """

    _provider_name = "rds_mysql"
    _class_path = "core.providers.memory.powermem.rds_mysql.RdsMysqlUserProfileStore"

    def __init__(
        self,
        table_name: str = "user_profiles",
        connection_args: Optional[Dict[str, Any]] = None,
        host: Optional[str] = None,
        port: Optional[str] = None,
        user: Optional[str] = None,
        password: Optional[str] = None,
        db_name: Optional[str] = None,
        **kwargs,
    ):
        self.table_name = table_name
        self.primary_field = "id"
        # UserMemory 从向量存储的 connection_args 取连接参数传入
        args = connection_args or {}
        self.connection_args = {
            "host": host or args.get("host") or "127.0.0.1",
            "port": port or args.get("port") or "3306",
            "user": user or args.get("user") or "root",
            "password": password if password is not None
            else (args.get("password") or ""),
            "db_name": db_name or args.get("db_name") or "powermem",
        }
        self._conn = _MysqlConnection(
            self.connection_args["host"], self.connection_args["port"],
            self.connection_args["user"], self.connection_args["password"],
            self.connection_args["db_name"],
        )
        self._create_table()

    def _create_table(self):
        """建表（不存在时）；结构与 OceanBase user_profiles 表一致。"""
        cur = self._conn.execute("SHOW TABLES LIKE %s", (self.table_name,))
        if cur.fetchone() is None:
            sql = (
                f"CREATE TABLE `{self.table_name}` ("
                "`id` BIGINT NOT NULL, "
                "`user_id` VARCHAR(128) DEFAULT NULL, "
                "`profile_content` LONGTEXT, "
                "`topics` JSON DEFAULT NULL, "
                "`created_at` VARCHAR(128) DEFAULT NULL, "
                "`updated_at` VARCHAR(128) DEFAULT NULL, "
                "PRIMARY KEY (`id`), "
                "KEY `idx_user_id` (`user_id`)"
                ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4"
            )
            self._conn.execute(sql)
            logger.info("已创建用户画像表 %s", self.table_name)
        else:
            logger.info("沿用已存在的用户画像表 %s", self.table_name)

    @staticmethod
    def _parse_topics(topics) -> Optional[Dict[str, Any]]:
        """topics 列可能是 dict（驱动解析）或 str（裸 JSON 文本）。"""
        if isinstance(topics, dict):
            return topics
        if isinstance(topics, str) and topics:
            try:
                return json.loads(topics)
            except json.JSONDecodeError:
                return None
        return None

    def save_profile(self, user_id: str, profile_content: Optional[str] = None,
                     topics: Optional[Dict[str, Any]] = None) -> int:
        """按设备保存画像。并发首次写入时复用已提交的画像 ID。"""
        retries = 2
        while True:
            try:
                with self._conn.repeatable_read_transaction() as cur:
                    profile_id = self._save_profile(cur, user_id, profile_content, topics)
            except pymysql.err.OperationalError as error:
                # 并发首写可能先取得同一间隙的锁，再在插入时死锁。重跑整个查写事务。
                if error.args[0] != ER.LOCK_DEADLOCK or not retries:
                    raise
                retries -= 1
            else:
                logger.debug("已保存画像 user_id=%s id=%s", user_id, profile_id)
                return profile_id

    def _save_profile(self, cur: DictCursor, user_id: str, profile_content: Optional[str],
                      topics: Optional[Dict[str, Any]]) -> int:
        """锁定当前画像。首次保存时由 InnoDB 锁定该设备对应的索引间隙。"""
        now = serialize_datetime(get_current_datetime())
        cur.execute(
            f"SELECT `{self.primary_field}` FROM `{self.table_name}` "
            "WHERE `user_id` = %s ORDER BY `id` DESC LIMIT 1 FOR UPDATE",
            (user_id,),
        )
        existing = cur.fetchone()
        if existing:
            profile_id = existing[self.primary_field]
            sets = ["`updated_at` = %s"]
            params: list = [now]
            if profile_content is not None:
                sets.append("`profile_content` = %s")
                params.append(profile_content)
            if topics is not None:
                sets.append("`topics` = %s")
                params.append(json.dumps(topics, ensure_ascii=False))
            params.append(profile_id)
            cur.execute(
                f"UPDATE `{self.table_name}` SET {', '.join(sets)} "
                f"WHERE `{self.primary_field}` = %s",
                tuple(params),
            )
        else:
            profile_id = generate_snowflake_id()
            cur.execute(
                f"INSERT INTO `{self.table_name}` "
                f"(`{self.primary_field}`, `user_id`, `profile_content`, `topics`, "
                "`created_at`, `updated_at`) VALUES (%s, %s, %s, %s, %s, %s)",
                (profile_id, user_id, profile_content,
                 json.dumps(topics, ensure_ascii=False) if topics is not None else None,
                 now, now),
            )
        return profile_id

    def get_profile_by_user_id(self, user_id: str) -> Optional[Dict[str, Any]]:
        """按 user_id 取唯一画像（最新一条）。"""
        cur = self._conn.execute(
            f"SELECT `{self.primary_field}` AS `id`, `user_id`, `profile_content`, "
            f"`topics`, `created_at`, `updated_at` FROM `{self.table_name}` "
            "WHERE `user_id` = %s ORDER BY `id` DESC LIMIT 1",
            (user_id,),
        )
        row = cur.fetchone()
        if not row:
            return None
        row["topics"] = self._parse_topics(row.get("topics"))
        return row

    def get_profile(self, user_id: Optional[str] = None, fuzzy: bool = False,
                    main_topic: Optional[List[str]] = None,
                    sub_topic: Optional[List[str]] = None,
                    topic_value: Optional[List[str]] = None,
                    limit: Optional[int] = 100,
                    offset: Optional[int] = 0) -> List[Dict[str, Any]]:
        """按条件列画像。SQL 层做 user_id 过滤，topics 过滤在应用层完成
        （JSON_CONTAINS_PATH 语义在 MySQL 与 OceanBase 间有差异，应用层
        过滤与 sqlite 后端行为一致）。"""
        sql = (f"SELECT `{self.primary_field}` AS `id`, `user_id`, "
               "`profile_content`, `topics`, `created_at`, `updated_at` "
               f"FROM `{self.table_name}`")
        params: list = []
        if user_id is not None:
            if fuzzy:
                sql += " WHERE `user_id` LIKE %s"
                params.append(f"%{user_id}%")
            else:
                sql += " WHERE `user_id` = %s"
                params.append(user_id)
        sql += " ORDER BY `id` DESC"
        cur = self._conn.execute(sql, tuple(params))
        rows = cur.fetchall()

        # 应用层 topics 过滤（与 sqlite 后端语义一致）
        def path_exists(obj: Any, path: str) -> bool:
            if not path.startswith("$."):
                path = "$." + path
            current: Any = obj
            for part in path[2:].split("."):
                if isinstance(current, dict) and part in current:
                    current = current[part]
                else:
                    return False
            return True

        def value_exists(obj: Any, value: str) -> bool:
            if isinstance(obj, dict):
                return any(value_exists(v, value) for v in obj.values())
            if isinstance(obj, list):
                return any(value_exists(v, value) for v in obj)
            return str(obj) == str(value)

        def matches_filters(topics) -> bool:
            if not topics or not isinstance(topics, dict):
                return not main_topic and not sub_topic and not topic_value
            if main_topic and not any(path_exists(topics, f"$.{m}") for m in main_topic):
                return False
            valid_sub = [s for s in (sub_topic or []) if "." in s]
            if valid_sub and not any(path_exists(topics, f"$.{s}") for s in valid_sub):
                return False
            valid_values = [v for v in (topic_value or []) if v is not None]
            if valid_values and not any(value_exists(topics, v) for v in valid_values):
                return False
            return True

        results = []
        for row in rows:
            topics = self._parse_topics(row.get("topics"))
            if matches_filters(topics):
                row["topics"] = topics
                results.append(row)
        if offset and offset > 0:
            results = results[offset:]
        if limit and limit > 0:
            results = results[:limit]
        return results

    def delete_profile(self, profile_id: int) -> bool:
        """按画像 ID 删除。"""
        cur = self._conn.execute(
            f"DELETE FROM `{self.table_name}` WHERE `{self.primary_field}` = %s",
            (profile_id,),
        )
        deleted = cur.rowcount > 0
        if deleted:
            logger.debug("已删除画像 id=%s", profile_id)
        return deleted

    def count_profiles(self, user_id: Optional[str] = None, fuzzy: bool = False) -> int:
        """按 user_id 计数画像。"""
        sql = f"SELECT COUNT(*) AS cnt FROM `{self.table_name}`"
        params: list = []
        if user_id is not None:
            if fuzzy:
                sql += " WHERE `user_id` LIKE %s"
                params.append(f"%{user_id}%")
            else:
                sql += " WHERE `user_id` = %s"
                params.append(user_id)
        cur = self._conn.execute(sql, tuple(params))
        row = cur.fetchone()
        return int(row["cnt"]) if row else 0


def register_rds_mysql_provider() -> None:
    """把 rds_mysql 后端注册进 PowerMem SDK 的三个工厂注册表。

    VectorStoreFactory/UserProfileStoreFactory 通过注册表查找 provider 的
    class_path 后 importlib 加载；本模块位于聊天服务包内，SDK 无法自行
    发现，必须在构造 Memory/UserMemory 之前显式调用一次（幂等）。
    """
    from powermem.storage.factory import VectorStoreFactory

    VectorStoreFactory.register_provider(
        "rds_mysql",
        "core.providers.memory.powermem.rds_mysql.RdsMysqlVectorStore",
        RdsMysqlVectorStoreConfig,
    )
    # UserProfileStoreBase 的注册表挂在 __init_subclass__ 上：
    # 定义 RdsMysqlUserProfileStore 时已自动注册（_provider_name = "rds_mysql"），
    # 但 import 本模块前注册表里没有该项，因此 import 本身即完成注册。
    logger.debug("rds_mysql provider 已注册（vector store + user profile store）")
