# 04: 迁移历史邀请码宠物来源

**What to build:** 升级后，历史邀请码宠物按 `FREE` 口径参与免费领养和 NFC 替换规则，用户原有宠物和养成数据在迁移时继续留存。见 [父规范](../spec.md)。

**Blocked by:** [02 — 首页开放免费领取](02-enable-free-adoption.md)。

**Status:** resolved

## 验收条件

- [ ] 新增 Liquibase 变更集，迁移全部 `ai_pet.source=INVITE_CODE` 记录为 `FREE`，包括已逻辑删除记录，并更新字段说明。已有变更集保持原样。
- [ ] 在隔离数据库验证迁移前后差异。`NFC`、`FREE`、`DEVICE_BIRTH` 保持原值，宠物 ID、归属、原型、删除状态和其他业务数据保持原值。历史邀请码、核销和 NFC 领取记录完整留存。
- [ ] 用迁移后的数据验证未删除的历史宠物继续可在首页访问，并可被成功的 NFC 领取按 `FREE` 规则替换。已删除记录继续隐藏。
- [ ] 在发布说明中明确停止旧版后端写入后再确认迁移结果，并说明如何核对 `INVITE_CODE` 已清零。迁移只改变历史邀请码宠物的分类，设备出生流程及 `DEVICE_BIRTH` 记载不变。
- [ ] 同步「领养名额规则」「渠道互斥」「宠物来源」和相关决策记录，明确 ADR 0007 的替换规则延续至 `FREE`，逻辑删除仍遵循 ADR 0006。

## Resolution

- **Merge commit:** `c4185bb8` (`merge: ticket 04 迁移历史邀请码宠物来源为 FREE`)
- **Source branch:** `impl/04-migrate-invite-pet-sources` @ `c407e59a`
- **Merged into:** `f-egg-free-adoption` (clean merge, no conflicts)
- **What was merged:**
  - 新增 Liquibase 变更集 `202612011000.sql`：将全部 `ai_pet.source=INVITE_CODE` 记录（含已逻辑删除）迁移为 `FREE`，并更新字段注释
  - `db.changelog-master.yaml` 注册新变更集
  - `PetEntity.java` 与 `PetVO.java` 字段注释同步
  - 新增 `PetSourceMigrationContractTest`（2 例）与 `PetSourceMigrationIntegrationTest`（4 例，Testcontainers 隔离库验证迁移前后差异）
  - 发布说明 `.scratch/egg-free-adoption/release-notes-04-migrate-invite-pet-sources.md`
  - `GLOSSARY.md` 同步「领养名额规则」「渠道互斥」「宠物来源」三词条；ADR 0007 增补延续说明
- **Test results:** `mvn test -Dtest='PetSourceMigration*,PetAdoptionModuleTest' -DskipTests=false` → Tests run: 28, Failures: 0, Errors: 0, Skipped: 0（PetSourceMigrationContractTest 2/2、PetAdoptionModuleTest 22/22、PetSourceMigrationIntegrationTest 4/4）
