# 02: 首页开放免费领取

**What to build:** 当前没有宠物的用户完成微信登录后，可从首页直接免费领取一颗蛋并开始孵化。账号已有未删除的宠物时，首页继续展示现有宠物。见 [父规范](../spec.md)。

**Blocked by:** [01 — NFC 领取成功后替换免费宠物](01-nfc-replace-free-pet.md)。

**Status:** resolved

## 验收条件

- [ ] 空首页显示「免费领取」，点击后直接提交。成功后刷新并展示新蛋，提交期间重复点击只发一次请求。会话失效或请求失败时能按现有登录和错误处理流程恢复或重试。
- [ ] 已登录账号可通过 `POST /pet/adopt` 在无请求体时领取。服务端随机分配锦鲤或玉兔，写入 `source=FREE` 并返回孵化中的宠物。带旧 `inviteCode` 字段的请求也按免费领取处理，既不核销也不触发演示快孵。
- [ ] 账号存在任意未逻辑删除的宠物时，服务端拒绝免费领取。删除最后一只宠物后可重新领取，已逻辑删除的记录不占名额。
- [ ] 免费领取与 NFC 确认使用同一用户级串行化。覆盖重复请求和两种领取路径的并发交错，最终状态满足免费名额、NFC 替换和同原型唯一性规则。
- [ ] 未绑定手机号的用户可完成领取和孵化。破壳成功并完成现有动画后，仍按账号执行手机号绑定门槛。回归验证领取页面、接口和孵化状态。

## Resolution

- **Merge commit:** `e2d31ee0` (`merge: ticket 02 首页开放免费领取`)
- **Summary:** Merged `impl/02-enable-free-adoption` (commit `9c30f08f`) into `f-egg-free-adoption`. Changes span backend (`manager-api`) and frontend (`egg-miniprogram`):
  - Backend: `PetController` accepts empty body for free adoption; `PetAdoptDTO` supports optional `inviteCode`; `PetAdoptionModule` adds free-adoption branch with random prototype (锦鲤/玉兔) and `source=FREE`; `PetServiceImpl` enforces single-pet limit for free channel; new integration test `PdcNfcClaimInviteReplacementIntegrationTest`; unit tests updated.
  - Frontend: `home.js` shows「免费领取」for empty state and submits directly; `home.wxml` updated; `pet-api.js` supports empty-body adopt call; tests updated.
- **Test results:**
  - Backend: `mvn test -Dtest='PetAdoptionModuleTest,PetServiceImplAdoptTest'` — 35 tests, 0 failures, 0 errors.
  - Frontend: `node main/egg-miniprogram/miniprogram/pages/home/home.test.js` — ALL PASS; `node main/egg-miniprogram/miniprogram/utils/pet-api.test.js` — ALL PASS.
- **Conflicts:** None.
