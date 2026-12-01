# 01: NFC 领取成功后替换免费宠物

**What to build:** 已有免费宠物的用户能够通过 NFC 领取新宠物。领取成功后，首页展示新宠物，成功页提示原体验宠物已被替换。原型相同和不同都适用。见 [父规范](../spec.md)。

**Blocked by:** None (can start immediately).

**Status:** resolved

## 验收条件

- [ ] NFC 预览和确认均允许替换该账号未删除的 `FREE` 宠物。数据迁移前，历史 `INVITE_CODE` 宠物继续适用同样的替换行为。本任务可用两种来源的测试记录独立验证。
- [ ] 已有同原型 `NFC` 或 `DEVICE_BIRTH` 宠物时，预览返回 `ALREADY_OWNED` 及已有宠物信息，确认在用户锁内复查。拒绝领取后，原宠物仍可用，卡仍可由符合资格的其他账号领取，领取记录不增加。
- [ ] 确认通过后，在同一事务内逻辑删除该账号所有未删除的可替换宠物，再创建 `NFC` 宠物、写领取记录并消耗资产。保留其他原型的 NFC 宠物、同原型唯一索引和既有的 NFC 资产安全校验。
- [ ] 任一步骤失败时整笔回滚，原宠物及养成进度仍然可用，资产和领取记录保持原状。同卡重放返回原领取结果，重复确认不会再建宠、删宠或消耗资产。
- [ ] 成功页仅在发生替换时提示用户，首页刷新后展示新宠物。被替换宠物及关联内容按现有逻辑删除语义隐藏，原始数据留存。
- [ ] 用 NFC 预览、确认、重放及小程序页面回归验证同原型替换、异原型替换、同原型占用、并发确认、失败回滚和首页恢复。

## Resolution

- **Merge commit:** `8f1da371`
- **Source branch:** `impl/01-nfc-replace-free-pet` (commit `1dd3b4f1`)
- **Summary:** 合并了 NFC 领取成功后替换免费宠物的功能。修改了 `PetAdoptionModule` 以支持在 NFC 领取时逻辑删除现有 `FREE`/`INVITE_CODE` 宠物并创建新 `NFC` 宠物。新增了 `PetAdoptionModuleTest` 单元测试和 `PdcNfcClaimInviteReplacementIntegrationTest` 集成测试。
- **Implementer report:** 见分支 `impl/01-nfc-replace-free-pet` 上的实现与提交记录。
- **Smoke test:** `mvn test -Dtest=PetAdoptionModuleTest` — 16 个测试全部通过，无冲突。
