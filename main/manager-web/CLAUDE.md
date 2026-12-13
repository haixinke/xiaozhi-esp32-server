# CLAUDE.md

管理后台前端的全局规范统一维护在本文件中，适用于 Claude Code、Codex 等工具。新增或修改规范时只更新本文件，`AGENTS.md` 仅保留指向本文件的指引。同时遵循[仓库根目录指引](../../AGENTS.md)。

## 本地开发

`manager-web` 使用 Vue 2、Element UI、Vuex 和 Vue Router 3。命令在 `main/manager-web/` 下执行，脚本见 [package.json](package.json)。复现 [CI](../../.github/workflows/test.yml) 时使用 Node.js 20 和 `npm ci --no-audit --no-fund`。

- `npm run serve` 启动开发服务，默认地址为 [http://localhost:8001](http://localhost:8001)。[开发配置](.env.development) 将 `VUE_APP_API_BASE_URL` 设为 `/xiaozhi`，[Vue CLI 配置](vue.config.js) 将该前缀的请求转发至 `http://127.0.0.1:8002`。
- `npm run build` 生成生产构建。部署到子路径时核对 `VUE_APP_PUBLIC_PATH`，构建资源路径与路由基路径共用该配置。
- 业务接口按模块放在 [src/apis/module/](src/apis/module/)，由 [api.js](src/apis/api.js) 汇总。[httpRequest.js](src/apis/httpRequest.js) 使用 Flyio 处理 Bearer Token 和静默续期。排查登录状态时同时查看 [Vuex](src/store/index.js) 与 `localStorage` 中的 `token`、`userInfo`。

## 界面与文案

新增或修改页面、弹窗、按钮、表格及视觉样式前，先读 [DESIGN.md](DESIGN.md)。按钮用 `CustomButton`，弹窗用 `CustomDialog`，列表用 `CustomTable` 和 `CustomPagination`。沿用[共享组件](src/components/)的配色和交互，避免在页面中单独改写 Element UI 样式或引入另一套主题。

国际化文案使用 `$t` 引用。修改翻译键时，以 [zh_CN.js](src/i18n/zh_CN.js) 为基准同步 [src/i18n/](src/i18n/) 下的其他语言文件。

## 菜单与访问权限

[HeaderBar.vue](src/components/HeaderBar.vue) 根据 `GET /user/info` 返回的 `superAdmin` 和 `role` 控制菜单。旧会话缺少 `role` 时按 `admin` 处理，仍需单独判断 `superAdmin`。

| 菜单 | 显示条件 |
| --- | --- |
| 智能体管理 | 普通用户，以及角色为 `admin` 或 `operator` 的超管 |
| 模型配置、参数字典 | `superAdmin` 为真且角色为 `admin` |
| NFC 生产管理、运营管理 | `superAdmin` 为真 |
| 音色克隆、知识库、通讯录 | 对应的 `pubConfig.systemWebMenu.features` 开关已启用。超管的音色克隆下拉菜单还包含音色资源管理 |

[路由守卫](src/router/index.js) 对白名单以外的页面检查登录令牌。带有 `requiresAuth` 或 `requiresSuperAdmin` 的路由还会调用 [canAccessRoute](src/router/access.mjs)。当前 NFC 生产页面同时设置这两个标记，运营管理页面只设置 `requiresAuth`。

修改权限时分别核对菜单、直接访问 URL 和[后端授权](../manager-api/CLAUDE.md#认证与权限)。隐藏菜单不会限制直接访问，后端的超管权限检查也不区分 `admin` 与 `operator`。

## 验证

| 命令 | 检查范围 |
| --- | --- |
| `npm run check:template` | 递归编译 `src/` 下所有 Vue 模板。只检查指定文件时用 `npm run check:template -- src/components/HeaderBar.vue` |
| `npm run check:i18n` | 检查六种语言的重复键和键集合差异 |
| `npm test` | 依次运行 `test:contract` 和 `test:unit`。后者包括 [Vitest](vitest.config.js) 和 `test:legacy` |
| `npm run test:snapshot` | 单独运行智能体快照展示与接口测试 |
| `npm run verify:nfc-coverage` | 单独检查 `src/router/access.mjs` 和 `src/utils/pdcNfcState.mjs` 的覆盖率，行与分支阈值均为 80% |
