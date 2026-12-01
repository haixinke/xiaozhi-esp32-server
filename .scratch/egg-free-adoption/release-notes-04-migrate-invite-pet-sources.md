# 发布说明：迁移历史邀请码宠物来源（ticket 04）

**Liquibase 变更集**: `202612011000`（`main/manager-api/src/main/resources/db/changelog/202612011000.sql`）

## 变更内容

- `UPDATE ai_pet SET source='FREE' WHERE source='INVITE_CODE'`：将全部历史邀请码宠物（含已逻辑删除行）改写为 `FREE`。
- `ALTER TABLE ai_pet MODIFY COLUMN source ... COMMENT`：同步列注释，去掉 `INVITE_CODE` 取值、新增 `FREE` 取值。

只更新 `source` 字段与该列注释。宠物 `id`、`user_id`、`prototype`、`deleted_at`、孵化/破壳进度等业务列保持原值；历史邀请码签发记录、邀请码核销记录、NFC 领取记录等关联表均不受影响。

## 发布顺序

1. **先停止旧版后端写入**：确认所有运行中的 `manager-api` 实例已升级到不再写入 `source='INVITE_CODE'` 的版本（ticket 02 之后 `PetAdoptionModule.createInviteEgg` 不再被新调用路径触发；`POST /pet/adopt` 走免费领取分支统一写 `FREE`）。如有旧版实例并行，迁移执行后仍可能产生新的 `INVITE_CODE` 行。
2. **再执行 Liquibase 迁移**：新版后端启动时自动应用变更集 `202612011000`。
3. **迁移完成后核对**：执行下文核对 SQL，确认 `INVITE_CODE` 已清零。

## 核对 INVITE_CODE 已清零

```sql
-- 应为 0：迁移后 ai_pet 中不再存在 INVITE_CODE 行（含已删除行）
SELECT COUNT(*) AS invite_code_left
  FROM ai_pet
 WHERE source = 'INVITE_CODE';
```

期望结果：`invite_code_left = 0`。

如非零，说明仍有旧版后端在迁移执行后写入了 `INVITE_CODE`。排查步骤：

```sql
-- 看漏网行的创建时间：晚于迁移执行时间即为新写入
SELECT id, user_id, source, deleted_at, create_date
  FROM ai_pet
 WHERE source = 'INVITE_CODE'
 ORDER BY create_date DESC;
```

确认无旧版实例运行后，手工补迁：

```sql
UPDATE ai_pet SET source='FREE' WHERE source='INVITE_CODE';
```

## 其他取值不受影响

```sql
-- 迁移前后 NFC / FREE / DEVICE_BIRTH 数量应分别相等
SELECT source, COUNT(*) FROM ai_pet GROUP BY source;
```

## 迁移后行为

- 历史邀请码宠物（已迁移为 `FREE`）继续在首页可见、可继续孵化与养成。
- 用户成功领取 NFC 宠物时，按 `FREE` 替换规则在同一事务内逻辑删除这些宠物（ADR 0007 渠道互斥延续至 `FREE`）。
- 已逻辑删除的 `INVITE_CODE` 行迁移后仍为已删除状态，继续对用户隐藏，数据保留用于审计。
- 设备出生流程与 `DEVICE_BIRTH` 取值不变。
