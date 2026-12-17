#!/usr/bin/env python3
"""按 user_id 清理本地开发库中的普通用户账号及个人业务数据。

连接参数从 main/manager-api/src/main/resources/application-dev.yml 读取，
默认指向本地 Docker 容器 powermem-rds-test（127.0.0.1:13306/egg_database）。
密码不落命令行、不进 shell 历史。

用法:
    # 仅只读预检（默认）
    main/xiaozhi-server/venv/bin/python .claude/skills/purge-user/scripts/purge_user.py <user_id>

    # 实际清理：预检通过后在同一连接内执行 DELETE/UPDATE，校验全部为 0 才提交
    main/xiaozhi-server/venv/bin/python .claude/skills/purge-user/scripts/purge_user.py <user_id> --apply
"""
import argparse
import re
import sys
from pathlib import Path

import pymysql
import yaml

CONFIG_PATH = (
    Path(__file__).resolve().parents[4]
    / "main/manager-api/src/main/resources/application-dev.yml"
)
SQL_PATH = Path(__file__).resolve().parent / "purge_user.sql"

LOCAL_HOSTS = {"127.0.0.1", "localhost", "::1"}


def load_datasource(config_path: Path) -> dict:
    """解析 application-dev.yml，提取 JDBC url / username / password。"""
    with open(config_path, encoding="utf-8") as f:
        config = yaml.safe_load(f)
    druid = config["spring"]["datasource"]["druid"]
    url = druid["url"]
    # 展开 Spring 占位符 ${VAR:default}
    url = re.sub(r"\$\{[^}:]+:([^}]*)\}", r"\1", url)
    match = re.match(r"jdbc:mysql://([^:/]+):(\d+)/([^?]+)", url)
    if not match:
        sys.exit(f"无法解析 JDBC url: {url}")
    host, port, database = match.groups()
    return {
        "host": host,
        "port": int(port),
        "user": str(druid["username"]),
        "password": str(druid["password"]),
        "database": database,
    }


def split_statements(sql: str) -> list[str]:
    """按分号拆分 SQL，跳过单引号字符串与 -- 行注释中的分号。"""
    stmts: list[str] = []
    buf: list[str] = []
    i, n = 0, len(sql)
    in_quote = False
    while i < n:
        ch = sql[i]
        if in_quote:
            buf.append(ch)
            if ch == "\\" and i + 1 < n:
                buf.append(sql[i + 1])
                i += 2
                continue
            if ch == "'":
                if i + 1 < n and sql[i + 1] == "'":
                    buf.append(sql[i + 1])
                    i += 2
                    continue
                in_quote = False
            i += 1
            continue
        if ch == "'":
            in_quote = True
            buf.append(ch)
            i += 1
            continue
        if ch == "-" and i + 1 < n and sql[i + 1] == "-":
            end = sql.find("\n", i)
            end = n if end == -1 else end
            buf.append(sql[i:end])
            i = end
            continue
        if ch == ";":
            stmt = "".join(buf).strip()
            if _has_code(stmt):
                stmts.append(stmt)
            buf = []
            i += 1
            continue
        buf.append(ch)
        i += 1
    tail = "".join(buf).strip()
    if _has_code(tail):
        stmts.append(tail)
    return stmts


def _has_code(stmt: str) -> bool:
    """去掉注释和空白后是否仍有可执行代码。"""
    lines = []
    for line in stmt.splitlines():
        stripped = line.strip()
        if not stripped or stripped.startswith("--"):
            continue
        lines.append(stripped)
    return bool(lines)


def parse_sections(sql: str) -> dict[str, list[str]]:
    """按 `-- @section <name>` 标记切分 SQL 文件。"""
    sections: dict[str, list[str]] = {}
    current = "default"
    buf: list[str] = []
    for line in sql.splitlines():
        m = re.match(r"^\s*--\s*@section\s+(\w+)\s*$", line)
        if m:
            sections.setdefault(current, []).extend(split_statements("\n".join(buf)))
            current = m.group(1)
            buf = []
        else:
            buf.append(line)
    sections.setdefault(current, []).extend(split_statements("\n".join(buf)))
    sections.pop("default", None)
    return sections


def print_table(cur, title: str, empty_hint: str = "") -> list[tuple]:
    """执行当前游标查询并打印结果行，返回原始行。"""
    rows = cur.fetchall()
    if cur.description:
        cols = [col[0] for col in cur.description]
        print(f"{title}: {', '.join(cols)}")
        if not rows and empty_hint:
            print(f"  ({empty_hint})")
        for row in rows:
            print("  " + " | ".join("NULL" if v is None else str(v) for v in row))
    else:
        print(f"{title}: no result set")
    return list(rows)


def print_rows(rows: list[tuple], title: str) -> None:
    print(title)
    for row in rows:
        print("  " + " | ".join("NULL" if v is None else str(v) for v in row))


def run_section(cur, stmts: list[str], title: str) -> list[tuple]:
    """依次执行一段语句；SELECT 打印结果，返回最后一个结果集的行。"""
    rows: list[tuple] = []
    for stmt in stmts:
        cur.execute(stmt)
        if cur.description is not None:
            rows = print_table(cur, title)
    return rows


def main() -> None:
    parser = argparse.ArgumentParser(description="按 user_id 清理开发库普通用户数据")
    parser.add_argument("user_id", help="目标用户 ID（sys_user.id，纯数字）")
    parser.add_argument("--apply", action="store_true", help="实际执行删除并提交")
    parser.add_argument("--allow-remote", action="store_true", help="允许连接非本机数据库")
    args = parser.parse_args()

    uid = args.user_id.strip()
    if not uid.isdigit():
        sys.exit(f"user_id 必须是纯数字: {uid!r}")

    ds = load_datasource(CONFIG_PATH)
    if ds["host"] not in LOCAL_HOSTS and not args.allow_remote:
        sys.exit(
            f"拒绝连接非本机数据库 {ds['host']}:{ds['port']}；确认后附加 --allow-remote"
        )

    sql_text = SQL_PATH.read_text(encoding="utf-8")
    sections = parse_sections(sql_text)
    for name in ("precheck", "cleanup", "verify", "retained"):
        if name not in sections:
            sys.exit(f"SQL 文件缺少 @section {name}")

    conn = pymysql.connect(**ds, charset="utf8mb4", autocommit=False)
    try:
        with conn.cursor() as cur:
            cur.execute("SET NAMES utf8mb4 COLLATE utf8mb4_general_ci")
            # 本地 AliSQL 的向量索引仅支持 READ COMMITTED 事务隔离级别，memories 等向量表写入依赖该设置
            cur.execute("SET SESSION TRANSACTION ISOLATION LEVEL READ COMMITTED")
            cur.execute(f"SET @uid = '{uid}'")
            cur.execute("SET @uid_num = CAST(@uid AS UNSIGNED)")

            print(f"目标: {ds['user']}@{ds['host']}:{ds['port']}/{ds['database']}, user_id={uid}")
            print("=" * 60)
            print("[预检] sys_user")
            cur.execute("SELECT id, super_admin FROM sys_user WHERE id = @uid_num")
            user_rows = cur.fetchall()
            if not user_rows:
                sys.exit(f"未找到 sys_user.id = {uid}，终止")
            for row in user_rows:
                print("  " + " | ".join(str(v) for v in row))
                if int(row[1] or 0) == 1:
                    sys.exit(f"用户 {uid} 是超级管理员，拒绝清理")

            # 依次执行预检 SELECT：计数表 + 冲突检查
            for stmt in sections["precheck"]:
                if "COUNT(*)" not in stmt:
                    continue  # 账号校验已在上面单独执行
                cur.execute(stmt)
                rows = cur.fetchall()
                cols = [c[0] for c in cur.description]
                if cols[:2] == ["conflict", "cnt"]:
                    print_rows(rows, "[预检] 冲突检查:")
                    bad = [(r[0], r[1]) for r in rows if r[1]]
                    if bad:
                        print("发现归属冲突，需先人工处理:")
                        for name, cnt in bad:
                            print(f"  {name}: {cnt}")
                        sys.exit("预检未通过，终止")
                    print("  无冲突")
                else:
                    print_rows(rows, "[预检] 数据计数:")

            if not args.apply:
                print("=" * 60)
                print("仅预检模式，未修改数据。确认无误后追加 --apply 执行清理。")
                return

            print("=" * 60)
            print("[执行清理]")
            # 预检 SELECT 可能已开启快照读，清理前显式开新事务
            cur.execute("START TRANSACTION")
            try:
                run_section(cur, sections["cleanup"], "[清理]")
            except Exception as e:
                conn.rollback()
                print(f"清理阶段出错，已 ROLLBACK: {e}", file=sys.stderr)
                raise

            print("=" * 60)
            print("[提交前校验]")
            cur.execute(sections["verify"][0])
            verify_rows = cur.fetchall()
            print_rows(verify_rows, "[校验] remaining（应全为 0）:")
            remaining = [
                (row[0], row[1]) for row in verify_rows if int(row[1] or 0) != 0
            ]

            cur.execute(sections["retained"][0])
            print_rows(list(cur.fetchall()), "[保留资源]:")

            if remaining:
                conn.rollback()
                print("校验未通过，已 ROLLBACK。未清零项:")
                for name, cnt in remaining:
                    print(f"  {name}: {cnt}")
                sys.exit(1)

            conn.commit()
            print("=" * 60)
            print(f"清理完成并已 COMMIT: user_id={uid}")
    finally:
        conn.close()


if __name__ == "__main__":
    main()
