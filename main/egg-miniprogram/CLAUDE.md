# CLAUDE.md

本文件为 Claude Code (claude.ai/code) 在本仓库中工作时提供指引。

## 项目概述

`egg-miniprogram` 是"蛋宝宝"微信小程序：孵化型 AI 宠物小程序，核心流程为 **领取蛋 → 孵化修炼 → 破壳 → 语音对话**。属于 [xiaozhi-esp32-server](../..) 生态，与后端 `manager-api`（Java，端口 8002）和聊天服务 `xiaozhi-server`（Python，WS 端口 8000）协同。

- **技术栈**：微信原生小程序（JS / WXML / WXSS / JSON），无构建工具、无包管理器
- **工程根**：`project.config.json` 中 `miniprogramRoot: "miniprogram/"`，开发者工具导入 `main/egg-miniprogram/`
- **AppID**：`wx661d20e88437af73`
- **设计规范**：[DESIGN.md](./DESIGN.md)

### 与其它子项目的关系

| 交互对象 | 子项目 | 用途 |
|---|---|---|
| 后端管理服务 | `main/manager-api/`（Java Spring Boot，端口 8002，上下文 `/xiaozhi`） | 微信注册登录、宠物创建/孵化/破壳、设备绑定 |
| 聊天服务 | `main/xiaozhi-server/`（Python，WebSocket 端口 8000） | 破壳后语音对话（ASR → LLM → TTS） |

## 目录结构

```
main/egg-miniprogram/
├── project.config.json / project.private.config.json
├── AGENTS.md / DESIGN.md / README.md
├── docs/                        # PRD 与附件
├── scripts/verify-project.js    # 工程完整性校验
└── miniprogram/                 # 小程序源码根
    ├── app.js / app.json / app.wxss
    ├── assets/  components/  sitemap.json
    ├── config/                  # api.js（BASE_URL）、wish-questions.js、age-ranges.js 等
    ├── libs/opus/               # Opus 解码库
    ├── pages/                   # 25 个页面（见 app.json）
    └── utils/                   # 27 个模块，按职责命名（*-api.js 为后端封装）
        ├── request.js           # HTTP 封装（Bearer token，401 静默重登）
        ├── auth.js              # 登录态管理
        ├── pet-store.js         # 宠物状态缓存层（PetVO ↔ 本地 pet 映射）
        ├── ota.js / websocket.js / audio.js   # 语音链路：WS 凭证 → 连接管理 → Opus 播放
        └── *.test.js            # 单元测试（node 直跑）
```

页面清单见 `app.json`（tabBar 为 `home` + `my`）。自定义组件 14 个，见 `components/`（`nav-bar`、`egg-avatar`、`pet-avatar`、`doodle-editor`、`incubation-scene`、`mood-badge` 等）。

## 核心链路路由速查

| 链路 | 入口页面 → 后端/API |
|---|---|
| 微信登录 | `app.js` → `wx.login` → `POST /wechat/login` |
| 手机号绑定 | `pages/home` 破壳动画结束且服务端成功后 → `POST /wechat/bindPhone`（账号级后续功能门槛） |
| 领养（免费） | `pages/welcome`「进入快乐仙岛」或 `pages/home` 空态 → 分包 `pre-hatch/pages/island`（擦云选蛋）→ `pre-hatch/pages/certificate`（长按盖印时 `POST /pet/adopt`，无请求体，服务端按 FREE 随机原型）；NFC 触碰 → `pages/nfc-claim` → 预览/确认接口 |
| 孵化修炼 | `pages/home` 等 → `POST /pet/{id}/hatch-action` |
| 破壳 | `pet-store.createCollectionCard()` → `POST /pet/{id}/hatch`，与破壳动画共同结束后刷新首页 |
| 每日心情 | `GET /pet/list` 懒生成 `todayMood`，无值时前端本地 fallback |
| 听你说答题 | `pages/listen` → `listen-session.js` 管理答题会话 → `listen-api.js` 调用抽题、提交与反馈查询 |
| 语音对话 | `pages/chat` → `ota.js` 取 WS 凭证 → `websocket.js` → `audio.js` 播放 |

登录态由 `utils/auth.js` 管理（提前 5 分钟续期，401 静默重登）。

`pet-store.js` 为本地缓存入口，内部由 `pet-roster.js` 管理宠物列表与当前选择。`refreshPets()` 统一接受后端完整列表、排序、移除失效缓存并校正当前宠物；失败保留缓存。页面通过 `getPetSnapshot()` 回显、`selectPet(petId)` 切宠，避免页面旧对象覆盖最新资料。`savePetFromVO(vo)` 用于领养或 NFC 跳转等显式选择；改名、修炼和破壳的响应仅更新对应宠物，不改变用户最新选择。保留原缓存格式及旧单宠物字段兼容。**后端为唯一事实源**。

修改听你说的答题或生命周期行为时，先查看根目录 `GLOSSARY.md` 中的「答题」「答题会话」和「答题反馈文案」。`utils/listen-session.js` 集中答案、提交和反馈等待；页面通过 `resume/pause/dispose` 管理会话可见性与终止，音频、震动和奖励动画仍由页面管理。会话状态仅驻留内存，不将答案草稿写入本地缓存。

## 与后端服务 `manager-api` 的交互

`manager-api` 运行在 `http://<host>:8002/xiaozhi`。HTTP 封装在 `utils/request.js`（自动附加 Bearer token，401 静默重登）。`BASE_URL` 在 `config/api.js` 配置，本机联调用 `/mini-ip` skill 切换。

### 微信登录

- `POST /wechat/login`（匿名）：`wx.login` 的 `code` 换取 `token` + `openid` + `userId` + `hasPhone`
- `POST /wechat/bindPhone`（需认证）：`button open-type="getPhoneNumber"` 回调 `code` 绑定手机号
- `GET/PUT /wechat/profile`：查询/更新用户资料；`POST /wechat/avatar`：上传头像到 OSS

**token / openid / wx.login code 严禁落日志、严禁入库**。未绑定手机号可免费领取或通过 NFC 领取并体验孵化，破壳动画结束且服务端确认成功后，必须完成手机号绑定才能继续使用后续功能。手机号用于后续手机号登录，本次不新增手机号登录能力。

该门槛按账号全部宠物判断，覆盖存量账号、冷启动和回到前台，切换当前宠物不能绕过；已绑定账号不重复授权。首页复用手机号弹层，无跳过入口，拒绝或绑定失败保留破壳成果并允许重试，隐私与条款保持可读。后续页面显式使用 `utils/phone-gate.js` 的 `withPhoneGate`，在加载、显示和画布就绪生命周期先检查门槛；受限接口或 OTA 返回 `10228` 时保留登录态并回首页绑定，服务端仍是最终访问控制依据。


### 孵化状态机映射

前端 5 态由后端 2 态（`EGG`/`HATCHED`）+ 时间字段派生：

| 前端 stage | 条件 | 后端判定 |
|---|---|---|
| `empty` | 无 pet | `PetVO` 为空 |
| `waiting` | 距破壳 ≥ 24h，无加速 | `EGG` 且 `acceleratedMinutes=0` |
| `hatching` | 距破壳 ≥ 24h，有加速 | `EGG` 且 `acceleratedMinutes>0` |
| `soon` | 距破壳 < 24h | `EGG` |
| `ready` | 已到破壳时间 | `EGG` 且 `now ≥ expectedHatchTime` |
| `hatched` | 已破壳 | `HATCHED` |

### 孵化修炼（5 个加速动作）

减时模型（Model X）：adopt 设基线 `expectedHatchTime=now+7d`，动作累加 `acceleratedMinutes` 下推 `expectedHatchTime`（clamp ≥ 起点），进度满即时间到。前端进度条 = `acceleratedMinutes / 10080`。

| 动作 | type | 减时 | 幂等 | 前端页面 |
|---|---|---|---|---|
| 起昵称 | `NICKNAME` | 12h | 一次性 | `pages/nickname` |
| 摸一摸 | `CUDDLE` | 2h/日 | 每日 | `pages/home` 长按 |
| 许愿池 | `WISH` | 2h/日 | 每日 | `pages/wish` |
| 蛋蛋早教班 | `LESSON` | 2h/日 | 每日 | `pages/lesson` |
| 彩蛋涂鸦 | `DOODLE` | 12h | 一次性 | `pages/home`（doodle-editor 组件） |

"每日一次"由唯一索引 `uk_pet_action_date` 保证。减时分钟数以 manager-api `HatchActionType` 枚举现行值为准（每日动作现为 120 分/2h）。doodle 不做 AI 生图。详见 `docs/egg-pet-identity-and-hatch-api.md` 第 10 节。

### 设备 / 宠物身份模型

当前产品规则：**NFC 渠道可领养多只，同一原型（锦鲤/玉兔）全局限一只；免费渠道限一只，且被 NFC 领取替换**。原型占用全局判定、与渠道无关；重复领养由后端预检查拦截，两条领养入口（免费、NFC 触碰）共用错误码 `PET_ALREADY_EXISTS`(10206)。`openid` 不能当 device id。聊天身份下沉到宠物级：

```
微信用户(openid) ──1:N（NFC 按原型限一只；免费渠道限一只）── 蛋宝宝(ai_pet) ──1:1── 虚拟设备(ai_device) ──1:1── agent(ai_agent)
```

- 领养只建 `ai_pet`（`deviceId=null`）；破壳时才建 `ai_device` + `agent`（懒创建）
- `ai_device.id` = ASSIGN_UUID，`macAddress` = `ai_device.id`，`board` = `"wechat-egg-miniprogram"`
- `pet-store.js` 管理 `activePetId`；`chat.js` 从 `pet.deviceId` 获取 WS 凭证。未破壳 `deviceId=null`，不能进 chat

## 与聊天服务 `xiaozhi-server` 的交互

破壳后 `pages/chat` 通过 **WebSocket 直连 `xiaozhi-server`（端口 8000）**。自有实现：`ota.js`（获取 WS 凭证）→ `websocket.js`（WS 管理器）→ `audio.js`（Opus 解码播放）。

**OTA 流程**：`POST /xiaozhi/ota/`（`board.mac=activeDeviceId`）→ 响应含 `{ websocket: { url, token } }` → `WebSocketManager.connect(wsUrl, deviceId, token)`。

**WS 协议细节**（token 放 URL query、30s ping / 60s pong、断线指数退避 1/2/4/8/15s、消息 type `hello`/`stt`/`llm`/`tts`/`audio`/`goodbye`/`iot`、聊天状态机 `idle→thinking→speaking`）：见 `../miniprogram/CLAUDE.md`。

## 开发与校验命令

```bash
# 宠物一致性测试：真实页面与真实缓存组合
node main/egg-miniprogram/scripts/pet-consistency.test.js
node main/egg-miniprogram/miniprogram/utils/pet-roster.test.js
node main/egg-miniprogram/miniprogram/pages/hatch-guide/hatch-guide.test.js

# 听你说会话与页面生命周期
node main/egg-miniprogram/miniprogram/utils/listen-session.test.js
node main/egg-miniprogram/miniprogram/pages/listen/listen.test.js

# 工程完整性校验
node main/egg-miniprogram/scripts/verify-project.js

# 语法检查
find main/egg-miniprogram -type f -name '*.js' -print0 | xargs -0 -n1 node --check
find main/egg-miniprogram -type f -name '*.json' -print0 | xargs -0 -n1 jq empty
```

## 小程序自动化测试

**工具与完整用法见 [docs/miniprogram-e2e-testing.md](docs/miniprogram-e2e-testing.md)**。选型速查：

| 问题层级 | 工具 |
|---|---|
| utils/ 纯函数 | 现有 `*.test.js`（node 直跑） |
| 自定义组件渲染/事件 | miniprogram-simulate |
| 整页交互、WXML 绑定、手势、原生组件 | miniprogram-automator |


## 约定与注意事项

- 页面/组件保持四件套 `.js/.json/.wxml/.wxss`；新增页面在 `app.json` 注册；`navigationStyle: custom`，所有页面需自带 `nav-bar`。
- **样式修改必读 [DESIGN.md](./DESIGN.md)**。孵化期只展示蛋形，不展示背景场景（PRD 红线，`verify-project.js` 会校验）。
- 昵称限制：最多 10 个字符（5 汉字），含敏感词拦截。
- **不入库 / 不落日志**：AppSecret、token、openid、unionid、`wx.login` code 等。
- **WXML 数据绑定禁止使用 `prototype` 作为字段名**：`prototype` 是 JS 原型链保留属性，WXML 引擎会沿原型链命中 `Object.prototype` 而非自身属性，导致渲染空白。改用 `petType` 等别名。
- **认领仪式在 `pre-hatch` 分包**：擦云选蛋与认领书页面及 648KB 资源都在该分包，避免主包超过 2MB 上限。选中蛋不落库、不持久化（纯仪式），昵称仍走孵化期现有流程，`POST /pet/adopt` 只在认领书长按盖印成功时调用一次。

## 相关文档

- [DESIGN.md](./DESIGN.md) — 设计系统（改样式必读）
- [AGENTS.md](./AGENTS.md) — Codex 协作指引
- [README.md](./README.md) — 说明文档
- `../manager-api/CLAUDE.md` — 后端服务架构
