---
name: purge-user
description: 按 user_id 清理本地开发库中的普通用户账号及个人业务数据。连接 main/manager-api/src/main/resources/application-dev.yml 指向的本机 Docker MySQL（powermem-rds-test，127.0.0.1:13306/egg_database）。默认只做只读预检；加 --apply 在同一连接内删除并校验全部清零后提交，校验失败自动 ROLLBACK。用户说"删除用户数据"/"清理用户"/"purge user"/"按 user_id 删数据"时使用。仅清理数据库记录，不处理 OSS、Redis、RAGFlow。
---

# Purge User

按 `sys_user.id` 清理本地开发库中的普通用户账号及其个人业务数据。SQL 全文维护在 `scripts/purge_user.sql`，按 `-- @section` 分为 precheck / cleanup / verify / retained 四段，与人工执行脚本一致。

## 安全约束

- **仅限本机数据库**：默认拒绝连接非 `127.0.0.1` / `localhost` 主机；确需远程时显式加 `--allow-remote`。
- **默认 dry-run**：不带 `--apply` 只执行预检 SELECT，不修改任何数据。
- **拒绝超管**：`sys_user.super_admin = 1` 直接终止。
- **原子提交**：清理与校验在同一连接、同一事务中执行；校验段任一 remaining 非 0 即 `ROLLBACK`。SQL 报错也立即 `ROLLBACK`。
- **不清理远端**：OSS、Redis、RAGFlow 数据需按引用另行清理。

## 执行流程

1. **确认目标 user_id**：必须是纯数字字符串（如 `2130855106295394305`），由用户明确提供。
2. **Dry-run 预检**：运行不带 `--apply` 的命令，向用户展示预检计数和冲突检查结果。
3. **用户确认**：预检无 `other_devices_using_agents` / `other_pets_using_devices` 冲突，且用户明确同意删除后，再加 `--apply` 执行。
4. **汇报结果**：提交成功则报告已清理 user_id；保留资源清单（共享纠错文件、团队/共享知识库）有结果属正常。

## 用法

均需用 `main/xiaozhi-server/venv/bin/python` 运行（依赖 pymysql + pyyaml），在仓库根目录执行：

```bash
# 仅只读预检
main/xiaozhi-server/venv/bin/python .claude/skills/purge-user/scripts/purge_user.py <user_id>

# 实际清理（预检通过后在同一事务内清理、校验并提交）
main/xiaozhi-server/venv/bin/python .claude/skills/purge-user/scripts/purge_user.py <user_id> --apply
```

连接参数从 `main/manager-api/src/main/resources/application-dev.yml` 的 `spring.datasource.druid` 读取，密码不落命令行。`DB_HOST` / `DB_PORT` 占位符默认展开为 `127.0.0.1:13306`。

## 修改 SQL

调整清理范围时直接编辑 `scripts/purge_user.sql`，保持 `-- @section precheck|cleanup|verify|retained` 标记结构。脚本按分号拆分语句并跳过 `--` 注释与单引号字符串。
