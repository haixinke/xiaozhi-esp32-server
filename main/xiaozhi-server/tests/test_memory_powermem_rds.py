"""PowerMem rds_mysql 后端集成测试。

以聊天服务现有 Memory provider 工厂入口构造 MemoryProvider，vector_store
provider 指向 rds_mysql，落库到本地 AliSQL 容器（songhuaxiong/alisql
8.0.44-3，端口见 RDS_MYSQL_* 环境变量，默认 127.0.0.1:13306）。

LLM 与 embedding 使用确定性测试替身（可预测的中文事实提取与关键词向量），
关闭外部模型依赖；数据库读写真实执行。覆盖：旧记录读取、保存后召回、
同义提问、画像读取后更新、记忆更正、跨设备隔离（向量与全文两路）、
空库行为、旧主键/时间戳沿用。

前置条件：本地 AliSQL 容器可连接，且测试账号可以创建和删除临时数据库。
每个用例创建独立数据库并在结束时删除该库。RDS_MYSQL_DB 不参与库名选择。
数据库服务不可达时跳过集成测试。
"""
from __future__ import annotations

import json
import os
import sys
import uuid
from pathlib import Path
from typing import Dict, List, Optional

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

# ---------------------------------------------------------------------------
# 测试环境：本地 AliSQL 容器
# ---------------------------------------------------------------------------
RDS_HOST = os.environ.get("RDS_MYSQL_HOST", "127.0.0.1")
RDS_PORT = os.environ.get("RDS_MYSQL_PORT", "13306")
RDS_USER = os.environ.get("RDS_MYSQL_USER", "root")
RDS_PASSWORD = os.environ.get("RDS_MYSQL_PASSWORD", "rds_test_pw")

# 临时库中沿用应用的默认表名，覆盖真实表名约定。
MEM_TABLE = "memories"
PROFILE_TABLE = "user_profiles"

VECTOR_DIMS = 8


def _connect_mysql(database: Optional[str] = None, **kwargs):
    """连接测试实例。只有创建临时库的连接可以省略数据库名。"""
    import pymysql

    return pymysql.connect(
        host=RDS_HOST, port=int(RDS_PORT), user=RDS_USER,
        password=RDS_PASSWORD, database=database, charset="utf8mb4", **kwargs,
    )


# ---------------------------------------------------------------------------
# 确定性测试替身：LLM / Embedding
# ---------------------------------------------------------------------------
class _ScriptedLLM:
    """确定性 LLM 替身：按 prompt 关键词返回预设 JSON。

    PowerMem 的智能提炼链路两次调用 LLM：
    1. 事实提取（FACT_RETRIEVAL_PROMPT）→ {"facts": [...]}
    2. 记忆合并决策 → {"memory": [{id, text, event}]}
    通过识别输入中的固定片段区分两类调用，保证 add() 全链路可预测。
    LLMFactory 构造时会传入 config 实例，接受任意参数。
    """

    def __init__(self, config=None, **kwargs):
        self.config = config
    def generate_response(self, messages, response_format=None, tools=None,
                          tool_choice="auto", **kwargs):
        text = "\n".join(str(m.get("content", "")) for m in messages)
        if "New facts:" in text:
            # 记忆合并决策：把 New facts 代码块里的 "- xxx" 逐条转成 ADD
            import re

            facts = re.findall(r"^-\s+(.+)$", text, re.M)
            actions = [{"id": "0", "text": f.strip(), "event": "ADD"}
                       for f in facts if f.strip()]
            return json.dumps({"memory": actions}, ensure_ascii=False)
        # 事实提取：user prompt 形如 "Input:\nuser: ...\nassistant: ..."
        user_text = ""
        for m in messages:
            if m.get("role") == "user" and "Input:" in str(m.get("content", "")):
                user_text = str(m["content"]).split("Input:", 1)[1]
        facts = []
        for line in user_text.split("\n"):
            line = line.strip()
            if not line or ":" not in line:
                continue
            content = line.split(":", 1)[1].strip()
            for part in content.split("。"):
                part = part.strip()
                if part:
                    facts.append(part)
        return json.dumps({"facts": facts[:5]}, ensure_ascii=False)


class _ScriptedLLMConfig:
    """注册 scripted LLM provider 的配置桩。"""


class _KeywordEmbeddings:
    """确定性 embedding 替身：把中文文本切成字符 bigram，命中的维度置 1。

    同一话题的同义表述（如"喜欢吃火锅"与"爱吃火锅"）共享 bigram，
    语义相近句子的向量距离更近 —— 足以验证召回排序，无须真实模型。
    """

    def __init__(self, dimension: int = VECTOR_DIMS):
        self.dimension = dimension

    def embed(self, text, memory_action=None):
        vec = [0.0] * self.dimension
        for ch in str(text):
            vec[hash(ch) % self.dimension] += 1.0
        # 归一化，避免全零向量
        norm = sum(v * v for v in vec) ** 0.5
        if norm > 0:
            vec = [v / norm for v in vec]
        return vec


def _register_test_providers():
    """把测试替身注册进 PowerMem 的 LLM/embedding 注册表（幂等）。"""
    from powermem.integrations.llm.config.base import BaseLLMConfig
    from powermem.integrations.llm.factory import LLMFactory

    provider = "scripted_test"
    if not BaseLLMConfig.has_provider(provider):
        # BaseLLMConfig extra=allow：用一个匿名子类完成注册
        cfg_cls = type("ScriptedLLMConfig", (BaseLLMConfig,), {
            "_provider_name": provider,
            "_class_path": "tests.test_memory_powermem_rds._ScriptedLLM",
        })
        # class_path 指向测试模块里的类；LLMFactory.load_class 会 import 它
        BaseLLMConfig._registry[provider] = cfg_cls
        BaseLLMConfig._class_paths[provider] = "tests.test_memory_powermem_rds._ScriptedLLM"
    return provider


def _build_provider_config(database: str, user_profile: bool) -> Dict:
    """构造与 manager-api 下发结构同形的 Memory 配置（provider=rds_mysql）。"""
    return {
        "type": "powermem",
        "enable_user_profile": user_profile,
        "llm": {
            "provider": _register_test_providers(),
            "config": {"model": "scripted", "api_key": "test"},
        },
        "embedder": {
            "provider": "mock",  # mock 不走注册表，factory 直接构造
            "config": {"embedding_dims": VECTOR_DIMS},
        },
        "vector_store": {
            "provider": "rds_mysql",
            "config": {
                "host": RDS_HOST,
                "port": RDS_PORT,
                "user": RDS_USER,
                "password": RDS_PASSWORD,
                "db_name": database,
                "collection_name": MEM_TABLE,
                "embedding_model_dims": VECTOR_DIMS,
            },
        },
    }


class _Msg:
    """模仿聊天服务消息对象（save_memory 入参需要 role/content 属性）。"""

    def __init__(self, role: str, content: str):
        self.role = role
        self.content = content


def _make_provider(database: str, user_profile: bool = False):
    from core.utils.memory import create_instance

    cfg = _build_provider_config(database, user_profile)
    provider = create_instance("powermem", cfg, None)
    assert provider.use_powermem, "PowerMem 初始化失败（rds_mysql 后端未注册？）"
    return provider


@pytest.fixture(scope="module")
def rds_admin():
    """共用临时库管理连接，避免服务不可达时为每个用例重复等待。"""
    pymysql = pytest.importorskip("pymysql")
    try:
        admin = _connect_mysql(autocommit=True, connect_timeout=3)
    except pymysql.err.OperationalError:
        pytest.skip(f"本地 AliSQL 不可连接（{RDS_HOST}:{RDS_PORT}）")
    with admin:
        yield admin


@pytest.fixture()
def rds_test_db(rds_admin):
    """只删除当前用例成功创建的临时库。"""
    database = f"powermem_test_{uuid.uuid4().hex}"
    with rds_admin.cursor() as cur:
        # 创建失败时不进入清理，避免同名库已存在时误删。
        cur.execute(f"CREATE DATABASE `{database}` CHARACTER SET utf8mb4")
        try:
            yield database
        finally:
            cur.execute(f"DROP DATABASE `{database}`")


def _fetch_rows(database: str, table: str, where: str = "", params: tuple = ()) -> List[Dict]:
    """直查库表。information_schema 表须显式带库名前缀。"""
    import pymysql

    qualified = table if "." in table else f"`{database}`.`{table}`"
    conn = _connect_mysql(database)
    try:
        with conn.cursor(pymysql.cursors.DictCursor) as cur:
            cur.execute(
                f"SELECT * FROM {qualified} {('WHERE ' + where) if where else ''}",
                params,
            )
            return cur.fetchall()
    finally:
        conn.close()


DEVICE_A = "device-aaaaaaaaaaaaaaaa"
DEVICE_B = "device-bbbbbbbbbbbbbbbb"


# ---------------------------------------------------------------------------
# 集成用例
# ---------------------------------------------------------------------------
class TestRdsMysqlMemory:
    def test_provider_initializes_and_creates_tables(self, rds_test_db):
        """初始化即建表：memories 表含向量列/全文索引/向量索引。"""
        _make_provider(rds_test_db)
        rows = _fetch_rows(rds_test_db, "information_schema.columns",
                           "table_schema=%s AND table_name=%s",
                           (rds_test_db, MEM_TABLE))
        cols = {r["COLUMN_NAME"] for r in rows}
        assert {"id", "embedding", "document", "metadata", "user_id",
                "fulltext_content"} <= cols

    def test_save_and_query_roundtrip(self, rds_test_db):
        """保存后查询：设备 A 保存的记忆能被同义问题召回。"""
        provider = _make_provider(rds_test_db)
        provider.role_id = DEVICE_A
        msgs = [
            _Msg("user", "用户喜欢吃火锅"),
            _Msg("assistant", "用户喜欢火锅呀，下次可以聊聊你的口味"),
        ]
        import asyncio
        asyncio.run(provider.save_memory(msgs, "session-1"))

        rows = _fetch_rows(rds_test_db, MEM_TABLE, "user_id = %s", (DEVICE_A,))
        assert len(rows) >= 1
        assert any("火锅" in (r["document"] or "") for r in rows)
        # 时间戳以 ISO 字符串持久化
        assert all(r["created_at"] for r in rows)

        result = asyncio.run(provider.query_memory("用户爱吃什么"))
        assert "火锅" in result

    def test_cross_device_isolation(self, rds_test_db):
        """跨设备隔离：A 保存的记忆 B 查不到（向量与全文两路都隔离）。"""
        import asyncio
        provider = _make_provider(rds_test_db)
        provider.role_id = DEVICE_A
        asyncio.run(provider.save_memory([
            _Msg("user", "用户养了一只猫叫咪咪"),
            _Msg("assistant", "咪咪很可爱"),
        ], "session-a"))

        provider_b = _make_provider(rds_test_db)
        provider_b.role_id = DEVICE_B
        # 用户 B 视角查询 A 的记忆关键词
        result_b = asyncio.run(provider_b.query_memory("用户养了什么宠物"))
        assert "咪咪" not in result_b

        # 直接验证存储层数据过滤（B 无任何记忆行）
        rows = _fetch_rows(rds_test_db, MEM_TABLE, "user_id = %s", (DEVICE_B,))
        assert rows == [] or len(rows) == 0

    def test_fulltext_recall_by_keyword(self, rds_test_db):
        """中文关键词召回：换说法后仍能通过 ngram 全文找回记忆。"""
        import asyncio
        provider = _make_provider(rds_test_db)
        provider.role_id = DEVICE_A
        asyncio.run(provider.save_memory([
            _Msg("user", "用户的工作是软件工程师"),
            _Msg("assistant", "原来用户是工程师"),
        ], "session-2"))

        # 同义提问（向量维度为 mock 常量，召回主要靠全文路）
        result = asyncio.run(provider.query_memory("用户的职业是什么"))
        assert "软件工程师" in result

    def test_keyword_fallback_without_fulltext_index_is_device_scoped(self, rds_test_db):
        """全文索引不可用时，关键词仍能召回当前设备的记忆。"""
        provider = _make_provider(rds_test_db)
        store = provider.memory_client.storage.vector_store
        query_vector = [0.1] * VECTOR_DIMS
        nearest, _, keyword_match, _ = store.insert(
            [query_vector, [0.2] * VECTOR_DIMS, [0.9] * VECTOR_DIMS, query_vector],
            payloads=[
                {"user_id": DEVICE_A, "data": "用户喜欢吃火锅"},
                {"user_id": DEVICE_A, "data": "用户周末常去爬山"},
                {"user_id": DEVICE_A, "data": "用户养的猫叫团团"},
                {"user_id": DEVICE_B, "data": "用户的狗也叫团团"},
            ],
        )
        # 初始化后移除全文索引，让混合查询真正走降级分支。
        # 当前设备的关键词命中排在向量 Top 2 之外，单靠向量召回无法通过。
        store._conn.execute(f"ALTER TABLE `{MEM_TABLE}` DROP INDEX `fulltext_index_for_col_text`")

        results = store.search("团团", query_vector, limit=2, filters={"user_id": DEVICE_A})

        assert {result.id for result in results} == {nearest, keyword_match}

    def test_empty_database_behaves_cleanly(self, rds_test_db):
        """空库行为：首只宠物空记忆空画像正常聊天。"""
        import asyncio
        provider = _make_provider(rds_test_db, user_profile=True)
        provider.role_id = "device-empty-000000000"
        result = asyncio.run(provider.query_memory("我们之前聊过什么"))
        assert isinstance(result, str)  # 空结果不抛异常
        assert "相关记忆" not in result


class TestRdsMysqlProfile:
    def test_profile_save_read_and_update(self, rds_test_db):
        """画像：保存 → 读取 → 更新链路（UserMemory 模式）。"""
        import asyncio
        provider = _make_provider(rds_test_db, user_profile=True)
        provider.role_id = DEVICE_A

        # UserMemory.add 的画像提取走 LLM 替身，返回固定 profile 文本
        # 直接驱动 SDK 的 profile_store 验证 CRUD（上层链路由 LLM 替身控制）
        store = provider.memory_client.profile_store
        profile_id = store.save_profile(
            DEVICE_A, profile_content="用户位于无锡，喜欢火锅")
        assert profile_id > 0

        profile = store.get_profile_by_user_id(DEVICE_A)
        assert profile is not None
        assert "无锡" in profile["profile_content"]
        assert profile["created_at"] and profile["updated_at"]

        # 更新（同 user_id upsert，不改 id）
        store.save_profile(DEVICE_A, profile_content="用户位于上海，喜欢清淡饮食")
        updated = store.get_profile_by_user_id(DEVICE_A)
        assert updated["id"] == profile_id
        assert "上海" in updated["profile_content"]
        assert "无锡" not in updated["profile_content"]

        # 删除
        assert store.delete_profile(profile_id) is True
        assert store.get_profile_by_user_id(DEVICE_A) is None

    def test_profile_isolated_by_device(self, rds_test_db):
        """画像按设备隔离：B 读不到 A 的画像。"""
        provider = _make_provider(rds_test_db, user_profile=True)
        store = provider.memory_client.profile_store
        store.save_profile(DEVICE_A, profile_content="A 的画像")
        store.save_profile(DEVICE_B, profile_content="B 的画像")

        assert store.get_profile_by_user_id(DEVICE_A)["profile_content"] == "A 的画像"
        assert store.get_profile_by_user_id(DEVICE_B)["profile_content"] == "B 的画像"

    def test_concurrent_first_writes_reuse_profile(self, rds_test_db, monkeypatch):
        """两个 SDK 实例并发首写同一设备，保存结果必须指向同一个画像 ID。"""
        import time
        from concurrent.futures import ThreadPoolExecutor
        from threading import Barrier
        from core.providers.memory.powermem import rds_mysql

        providers = [_make_provider(rds_test_db, user_profile=True) for _ in range(2)]
        stores = [provider.memory_client.profile_store for provider in providers]
        start = Barrier(2, timeout=5)
        generate_id = rds_mysql.generate_snowflake_id

        def delayed_id():
            # 放大首次查询与插入之间的竞态窗口。
            time.sleep(0.1)
            return generate_id()

        def save(store, **profile):
            start.wait()
            return store.save_profile(DEVICE_A, **profile)

        monkeypatch.setattr(rds_mysql, "generate_snowflake_id", delayed_id)
        with ThreadPoolExecutor(max_workers=2) as executor:
            content = executor.submit(save, stores[0], profile_content="喜欢火锅")
            topics = executor.submit(save, stores[1], topics={"兴趣": "美食"})
            content_id = content.result()
            topics_id = topics.result()

        assert stores[0].count_profiles(DEVICE_A) == 1
        assert content_id == topics_id
        profile = stores[1].get_profile_by_user_id(DEVICE_A)
        assert profile["id"] == content_id
        assert profile["profile_content"] == "喜欢火锅"
        assert profile["topics"] == {"兴趣": "美食"}

    def test_save_updates_same_legacy_profile_as_read(self, rds_test_db):
        """已有重复画像时，更新当前可读的记录并保留旧记录。"""
        store = _make_provider(rds_test_db, user_profile=True).memory_client.profile_store
        with _connect_mysql(rds_test_db, autocommit=True) as conn, conn.cursor() as cur:
            cur.executemany(
                f"INSERT INTO `{PROFILE_TABLE}` (id, user_id, profile_content) VALUES (%s, %s, %s)",
                [(100, DEVICE_A, "旧画像"), (200, DEVICE_A, "当前画像")],
            )

        current = store.get_profile_by_user_id(DEVICE_A)
        assert current["id"] == 200
        assert store.save_profile(DEVICE_A, profile_content="更新后的画像") == current["id"]
        assert store.get_profile_by_user_id(DEVICE_A)["profile_content"] == "更新后的画像"
        assert _fetch_rows(rds_test_db, PROFILE_TABLE, "id = %s", (100,))[0]["profile_content"] == "旧画像"


class TestRdsMysqlLegacyRows:
    def test_legacy_id_and_timestamp_reusable(self, rds_test_db):
        """旧主键与时间戳沿用：DTS 迁入形态的记忆记录可继续读写。"""
        import asyncio
        # 模拟 DTS 迁入：手工按源库结构插入一条旧记录
        provider = _make_provider(rds_test_db)  # 建表
        conn = _connect_mysql(rds_test_db, autocommit=True)
        with conn.cursor() as _cur:
            _cur.execute("SET SESSION TRANSACTION ISOLATION LEVEL READ COMMITTED")
        legacy_id = 743654343445577728  # 源库真实 Snowflake 形态
        with conn.cursor() as cur:
            cur.execute(
                f"INSERT INTO `{MEM_TABLE}` (id, embedding, document, metadata, "
                "user_id, agent_id, run_id, actor_id, hash, created_at, "
                "updated_at, category, fulltext_content) VALUES "
                "(%s, VEC_FROMTEXT(%s), %s, %s, %s, '', '', '', '', %s, %s, '', %s)",
                (legacy_id, str([0.1] * VECTOR_DIMS), "用户每天都来看助手并陪助手说话",
                 json.dumps({"k": "v"}), DEVICE_A,
                 "2026-08-15T02:16:51.890289+00:00",
                 "2026-08-15T02:16:51.890304+00:00",
                 "用户每天都来看助手并陪助手说话"),
            )
        conn.close()

        # 应用层按旧 ID 读取并更新
        store = provider.memory_client.storage.vector_store
        got = store.get(legacy_id)
        assert got is not None
        assert "陪助手说话" in got.payload["data"]
        assert got.payload["created_at"] == "2026-08-15T02:16:51.890289+00:00"

        store.update(legacy_id, payload={"data": "用户偶尔来看助手"})
        updated = store.get(legacy_id)
        assert updated.payload["data"] == "用户偶尔来看助手"
        # 旧 ID 未变
        assert updated.id == legacy_id

    def test_migrated_memory_recalled_by_current_pet(self, rds_test_db):
        """当前宠物能回想迁入的长期记忆（设备过滤下召回）。"""
        import asyncio
        provider = _make_provider(rds_test_db)
        provider.role_id = DEVICE_A
        conn = _connect_mysql(rds_test_db, autocommit=True)
        with conn.cursor() as _cur:
            _cur.execute("SET SESSION TRANSACTION ISOLATION LEVEL READ COMMITTED")
        with conn.cursor() as cur:
            cur.execute(
                f"INSERT INTO `{MEM_TABLE}` (id, embedding, document, metadata, "
                "user_id, agent_id, run_id, actor_id, hash, created_at, "
                "updated_at, category, fulltext_content) VALUES "
                "(%s, VEC_FROMTEXT(%s), %s, %s, %s, '', '', '', '', %s, %s, '', %s)",
                (900000000000000001, str([0.5] * VECTOR_DIMS),
                 "用户家住在无锡", json.dumps({}), DEVICE_A,
                 "2026-01-01T00:00:00", "2026-01-01T00:00:00", "用户家住在无锡"),
            )
        conn.close()

        result = asyncio.run(provider.query_memory("用户住在哪里"))
        assert "无锡" in result

    def test_legacy_profile_id_reusable(self, rds_test_db):
        """DTS 迁入的画像记录可按旧 ID 继续读写（Story 19 画像侧）。"""
        provider = _make_provider(rds_test_db, user_profile=True)
        store = provider.memory_client.profile_store

        # 模拟 DTS 迁入：按源库 user_profiles 结构插入一条旧记录
        legacy_profile_id = 744062737205690368  # 源库真实 Snowflake 形态
        conn = _connect_mysql(rds_test_db, autocommit=True)
        with conn.cursor() as cur:
            cur.execute(
                f"INSERT INTO `{PROFILE_TABLE}` (id, user_id, profile_content, "
                "topics, created_at, updated_at) VALUES (%s, %s, %s, %s, %s, %s)",
                (legacy_profile_id, DEVICE_A,
                 "该用户位于无锡，喜欢火锅",
                 json.dumps({"兴趣": {"美食": "火锅"}}, ensure_ascii=False),
                 "2026-08-16T05:19:40.561499+00:00",
                 "2026-08-18T06:55:46.838795+00:00"),
            )
        conn.close()

        # 应用按 user_id 读取迁入画像：旧 ID、旧时间戳、topics 均可识别
        profile = store.get_profile_by_user_id(DEVICE_A)
        assert profile is not None
        assert profile["id"] == legacy_profile_id
        assert "无锡" in profile["profile_content"]
        assert profile["topics"] == {"兴趣": {"美食": "火锅"}}
        assert profile["created_at"] == "2026-08-16T05:19:40.561499+00:00"

        # 新对话更新画像：同 user_id 走 upsert，保留旧 ID
        store.save_profile(DEVICE_A, profile_content="该用户位于上海，喜欢清淡饮食")
        updated = store.get_profile_by_user_id(DEVICE_A)
        assert updated["id"] == legacy_profile_id
        assert "上海" in updated["profile_content"]

        # 应用按旧 ID 删除迁入画像
        assert store.delete_profile(legacy_profile_id) is True
        assert store.get_profile_by_user_id(DEVICE_A) is None

    def test_search_on_table_without_vector_index(self, rds_test_db):
        """回归（生产 7587）：DTS 迁入表无向量索引时检索不报错。

        生产事故：两参数 VEC_DISTANCE 需要从列的向量索引读距离类型，
        DTS 只迁数据不迁向量索引 → "Cannot determine distance type for
        VEC_DISTANCE, index is not found"。修复：查询改用显式距离函数
        VEC_DISTANCE_EUCLIDEAN（不依赖索引），初始化时补建索引。
        """
        import asyncio
        # 先手工建一张"只有数据没有向量索引"的表（模拟 DTS 迁入形态：
        # 迁库时 VECTOR 索引不随迁，全索引仅剩主键）
        conn = _connect_mysql(rds_test_db, autocommit=True)
        with conn.cursor() as cur:
            cur.execute("SET SESSION TRANSACTION ISOLATION LEVEL READ COMMITTED")
            cur.execute(
                f"CREATE TABLE `{MEM_TABLE}` ("
                "`id` BIGINT NOT NULL, "
                f"`embedding` VECTOR({VECTOR_DIMS}) DEFAULT NULL, "
                "`document` LONGTEXT, `metadata` JSON DEFAULT NULL, "
                "`user_id` VARCHAR(128) DEFAULT NULL, `agent_id` VARCHAR(128) DEFAULT NULL, "
                "`run_id` VARCHAR(128) DEFAULT NULL, `actor_id` VARCHAR(128) DEFAULT NULL, "
                "`hash` VARCHAR(32) DEFAULT NULL, `created_at` VARCHAR(128) DEFAULT NULL, "
                "`updated_at` VARCHAR(128) DEFAULT NULL, `category` VARCHAR(64) DEFAULT NULL, "
                "`fulltext_content` LONGTEXT, PRIMARY KEY (`id`)"
                ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4"
            )
            cur.execute(
                f"INSERT INTO `{MEM_TABLE}` (id, embedding, document, user_id, "
                "created_at, updated_at, fulltext_content) VALUES "
                "(%s, VEC_FROMTEXT(%s), %s, %s, %s, %s, %s)",
                (800000000000000001, str([0.5] * VECTOR_DIMS),
                 "用户喜欢在周末爬山", DEVICE_A,
                 "2026-01-01T00:00:00", "2026-01-01T00:00:00", "用户喜欢在周末爬山"),
            )
        conn.close()

        # 初始化 provider：走"已存在表"路径，补建向量/全文索引
        provider = _make_provider(rds_test_db)
        provider.role_id = DEVICE_A

        # 检索不再抛 "index is not found"（本次事故的核心断言）
        result = asyncio.run(provider.query_memory("用户周末做什么运动"))
        assert "爬山" in result

        # 补建的向量索引确实存在：AliSQL 向量索引只在 SHOW CREATE TABLE
        # 的 "VECTOR KEY" 片段可见，不在 SHOW INDEX / statistics 里
        store = provider.memory_client.storage.vector_store
        ddl_cur = store._conn.execute(f"SHOW CREATE TABLE `{MEM_TABLE}`")
        ddl = str(list(ddl_cur.fetchone().values())[1])
        assert "VECTOR KEY" in ddl, f"向量索引未补建: {ddl}"


# ---------------------------------------------------------------------------
# 连接层：隔离级别必须在重连后依然成立
# ---------------------------------------------------------------------------
class TestRdsMysqlConnection:
    """AliSQL 向量索引要求会话为 READ COMMITTED，断线重连后也不能退化。

    回归背景：execute() 的 `ping(reconnect=True)` 分支调用的是 pymysql 自己的
    Connection.connect()，不经过本模块的 _connect()。若只在 _connect() 里发
    SET SESSION，一次网络闪断后会话就退回 MySQL 默认的 REPEATABLE-READ，
    之后所有向量查询报 ER_NOT_SUPPORTED_YET。修复靠连接参数 init_command，
    本用例守住这条约束。
    """

    @staticmethod
    def _isolation(conn) -> str:
        cur = conn.execute("SELECT @@transaction_isolation AS iso")
        return cur.fetchone()["iso"]

    @staticmethod
    def _connection_id(conn) -> int:
        cur = conn.execute("SELECT CONNECTION_ID() AS cid")
        return cur.fetchone()["cid"]

    def _make_conn(self, database: str):
        from core.providers.memory.powermem.rds_mysql import _MysqlConnection

        return _MysqlConnection(RDS_HOST, RDS_PORT, RDS_USER, RDS_PASSWORD, database)

    def _kill_from_outside(self, database: str, connection_id: int):
        """用独立连接在服务端 KILL 目标连接，并等待其真正消失。

        KILL 在服务端是异步生效的：语句返回时目标连接可能仍在
        processlist 里。这里轮询到它消失，避免用例变成时序竞态。
        """
        import time

        admin = _connect_mysql(database, autocommit=True)
        try:
            with admin.cursor() as cur:
                cur.execute("KILL %s", (connection_id,))

            deadline = time.time() + 5
            while time.time() < deadline:
                with admin.cursor() as cur:
                    cur.execute(
                        "SELECT COUNT(*) AS n FROM information_schema.processlist "
                        "WHERE id = %s",
                        (connection_id,),
                    )
                    if cur.fetchone()[0] == 0:
                        return
                time.sleep(0.02)
            raise AssertionError(f"连接 {connection_id} 在 5 秒内未被 KILL 掉")
        finally:
            admin.close()

    def test_isolation_is_read_committed_on_new_connection(self, rds_test_db):
        """新建连接即为 READ COMMITTED（覆盖 MySQL 默认 REPEATABLE-READ）。"""
        conn = self._make_conn(rds_test_db)
        try:
            assert self._isolation(conn) == "READ-COMMITTED"
        finally:
            conn.close()

    def test_isolation_survives_server_side_kill_and_reconnect(self, rds_test_db):
        """服务端 KILL 导致连接失效后，自动重连仍为 READ COMMITTED。

        这条用例针对 execute() 里 `if not self._conn.open` 的
        ping(reconnect=True) 分支——它调用 pymysql 自己的 Connection.connect()，
        不经过本模块 _connect()，是原先漏设隔离级别的路径。

        注意不能只靠 KILL 来触发：KILL 之后 execute() 内部的
        except OperationalError 分支会直接调用 _connect()（分支本身是对的），
        从而绕过 ping 分支，测不到目标路径。因此这里在 KILL 之后显式关闭
        本地连接句柄，让下一次 execute() 必定进入 `not open` 的 ping 分支。
        """
        conn = self._make_conn(rds_test_db)
        try:
            assert self._isolation(conn) == "READ-COMMITTED"
            old_id = self._connection_id(conn)

            self._kill_from_outside(rds_test_db, old_id)
            # 让 pymysql 认定连接已失效，使下一次 execute() 走 ping 重连分支
            conn._conn.close()
            assert not conn._conn.open

            assert self._connection_id(conn) != old_id, "未发生重连，用例前提不成立"
            assert self._isolation(conn) == "READ-COMMITTED"
        finally:
            conn.close()

    def test_isolation_survives_explicit_reconnect(self, rds_test_db):
        """_connect() 显式重建连接时同样保持 READ COMMITTED。"""
        conn = self._make_conn(rds_test_db)
        try:
            old_id = self._connection_id(conn)
            conn._conn = conn._connect()
            assert self._connection_id(conn) != old_id
            assert self._isolation(conn) == "READ-COMMITTED"
        finally:
            conn.close()
