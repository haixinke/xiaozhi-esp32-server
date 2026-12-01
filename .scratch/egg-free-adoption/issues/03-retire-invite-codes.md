# 03: 下线邀请码入口、分享带码和发码核销

**What to build:** 小程序用户通过免费领取或 NFC 开始养成。用户可继续普通分享，打开旧邀请链接时进入普通首页。发码和核销下线后，历史记录仍可追溯。见 [父规范](../spec.md)。

**Blocked by:** [02 — 首页开放免费领取](02-enable-free-adoption.md)。

**Status:** resolved

## 验收条件

- [ ] 「我的」页菜单移除「我的激活码」及其跳转。我的卡册、对话记录、系统设置和帮助中心按原顺序显示，各入口可正常跳转。
- [ ] 移除邀请码输入和展示入口、分享带码及相关缓存和待处理状态。检查首页、「我的」和收藏卡等分享入口仍能普通分享。打开含旧 `inviteCode` 的链接时进入普通首页，有效的 NFC 领取意图继续进入 NFC 流程。
- [ ] 注册或登录时停止生成个人码，停用个人和企业邀请码签发及核销入口，清理任务 02 完成后遗留的演示快孵码配置。历史发码及核销记录留存。
- [ ] 同步实际可见的帮助、条款及隐私说明，清理依赖手输邀请码的内容并核对现有实体蛋领取提示。保留当前 NFC 领取和售后说明中仍适用的内容。
- [ ] 回归验证普通分享、旧邀请链接、NFC 启动、「我的」页导航，以及微信登录和旧邀请码入口的下线结果。

## Resolution

- **Merge commit:** `9e17d145`
- **Source branch:** `impl/03-retire-invite-codes` @ `f3287ff0`
- **Merged into:** `f-egg-free-adoption`（基于 `c4185bb8`，无冲突）

### 变更摘要

- **小程序**：删除 `invite-codes`、`add-device` 页面及 `invite-api`/`share-invite` 工具；「我的」页移除「我的激活码」入口；首页、收藏卡、欢迎页去掉分享带码逻辑；帮助、条款、隐私文案同步下线手输邀请码说明。
- **后端**：`InviteController` 收缩为只读历史接口；删除 `InviteCodeCreateDTO`/`UpdateDTO`/`ConsumeDTO`、`InviteCodeGenerator`、`InviteConsumeVO`、`InviteConsumeConcurrencyTest`、`InviteServiceImplTest`、`InviteCodeGeneratorTest`；`InviteService`/`Impl` 移除签发与核销；`WechatServiceImpl` 注册/登录不再生成个人码；`application.yml` 清理演示快孵码配置。
- **测试同步**：更新 NFC 替换、Pet 各 Service、Wechat 登录/Profile 等既有测试，去除对邀请码下发的断言。

### 验证结果

- 后端：`mvn test -Dtest='WechatServiceImplLoginTest,PetServiceImplAdoptTest,PetAdoptionModuleTest'` → 37/37 PASS
- 前端：`node miniprogram/pages/my/my.test.js` → ALL PASS；`node miniprogram/pages/home/home.test.js` → ALL PASS
