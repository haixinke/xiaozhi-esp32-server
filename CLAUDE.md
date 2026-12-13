# CLAUDE.md

本文件统一维护 `xiaozhi-esp32-server` 的全局规范，适用于 Claude Code、Codex 等工具。跨项目规则只更新根目录的 `CLAUDE.md`，模块专属规则只更新对应模块的 `CLAUDE.md`。各级 `AGENTS.md` 仅作为指引入口。

## 项目定位

按任务选择工作目录，先读对应的项目指引。下表列出本仓库跟踪的主要项目，端口为本地开发默认值。

| 项目与指引 | 工作目录 | 职责与入口 |
| --- | --- | --- |
| [聊天服务](main/xiaozhi-server/CLAUDE.md) | `main/xiaozhi-server/` | Python 3.12，实时语音对话和 AI 模型调用。WebSocket 端口 8000，HTTP 端口 8003 |
| [后端服务](main/manager-api/CLAUDE.md) | `main/manager-api/` | Java 21、Spring Boot，管理端与小程序业务接口、设备管理、聊天配置。HTTP 端口 8002，路径前缀 `/xiaozhi` |
| [管理后台前端（智控台）](main/manager-web/CLAUDE.md) | `main/manager-web/` | Vue 2、Element UI，开发端口 8001 |

**工作范围限制**　`main/digital-human/` 和 `main/manager-mobile/` 始终排除在工作范围之外，不读取、修改、构建或引用其中的内容。

### 独立仓库

以下目录由 [忽略规则](.gitignore) 排除，克隆主仓库后可能不存在。进入对应目录后先用 `git rev-parse --show-toplevel` 和 `git remote get-url origin` 确认仓库归属，按该仓库的指引开发、测试、提交和推送。保留忽略规则，不将独立仓库的文件强制加入主仓库。

- 本项目中的“小程序”统一指**蛋宝宝小程序**，工作目录为 `main/egg-miniprogram/`，远端为 [haixinke/egg-miniprogram](https://github.com/haixinke/egg-miniprogram)。修改前阅读该目录的 `CLAUDE.md`。主仓库保留拆分前的历史，无需清理。
- **H5 小游戏**中，「瓶空一翻」位于 `main/games/`，「今日一签」位于 `main/games/daily-fortune/`。两者分别由独立的 Git 仓库管理。

## 跨服务调用

- **管理与业务接口**　智控台开发服务器通过 [Vue 代理](main/manager-web/vue.config.js) 将 `/xiaozhi` 请求转给后端服务。蛋宝宝小程序也通过后端服务完成登录、领养、孵化和设备绑定。
- **实时对话**　全模块部署下，蛋宝宝小程序通过后端服务的 `POST /xiaozhi/ota/` 获取 WebSocket 地址和凭据，再直连聊天服务。ESP32 设备也通过 WebSocket 与聊天服务交互。
- **聊天配置**　聊天服务启动前需要本地 `main/xiaozhi-server/data/.config.yaml`。配置了 `manager-api.url` 时，[聊天服务客户端](main/xiaozhi-server/config/manage_api_client.py) 启动时请求 `/config/server-base`，设备接入时请求 `/config/agent-models`。接口由后端 [ConfigController](main/manager-api/src/main/java/xiaozhi/modules/config/controller/ConfigController.java) 提供。未配置该地址时，[配置加载器](main/xiaozhi-server/config/config_loader.py) 用本地配置递归覆盖 `config.yaml`。
- **数据存储**　后端开发环境使用 MySQL 和 Redis，连接设置见 [application-dev.yml](main/manager-api/src/main/resources/application-dev.yml)。业务库变更通过 [Liquibase 主变更日志](main/manager-api/src/main/resources/db/changelog/db.changelog-master.yaml) 管理。聊天服务使用 PowerMem 时，按实际记忆配置确认存储后端。

## 开发与验证

以下命令从仓库根目录执行。模块依赖、启动步骤、定向测试和数据隔离要求见各项目指引。

- 后端测试优先使用 [scripts/test-api.sh](scripts/test-api.sh)。例如 `bash scripts/test-api.sh WechatPhoneGateTest`。支持逗号分隔的多个类名和 `'类名#方法名'`，不传参数运行全部后端测试。脚本已显式关闭 Maven 的默认跳过测试选项。
- [Makefile](Makefile) 提供 `make test-python`、`make test-java` 和 `make test-web`。`make test` 依次运行这三项。Python 使用当前环境的 `python`，Java 集成测试需确认隔离环境，前端会先执行 `npm ci`。复现 CI 时以 [测试工作流](.github/workflows/test.yml) 为准。
- 只读查询开发库可用 `main/xiaozhi-server/venv/bin/python scripts/db-query.py "SHOW TABLES"`。[查询脚本](scripts/db-query.py) 依赖 PyMySQL 和 PyYAML，读取开发配置中的 JDBC 地址和凭据。它使用占位符的默认值，不读取环境变量覆盖的主机和端口。执行前确认目标库，禁止在命令行写入密码。
- 遇到 Lombok 生成成员缺失或 worktree 未加载等 IDE 诊断时，先核对工作目录和工具链，再用对应模块的编译命令验证。例如在 `main/manager-api/` 下使用 JDK 21 运行 `mvn -q compile`。不要仅凭 IDE 提示修改业务代码。

## 代码与协作规范

- **新增代码须有简洁中文注释。** Java 类、接口、枚举用 Javadoc 说明职责和业务语义。概率、状态流转、并发、幂等和边界条件等关键逻辑就地解释设计原因。补注释时保持既有逻辑不变，不泄露密钥、令牌或用户数据。
- **代码定位**　查找业务概念、字段、接口或常量时，先用 `graphify query "概念"` 定位候选文件，再核对源码。首次生成图谱和修改代码后运行 `graphify update .`。本地图谱 `graphify-out/` 不提交。
- **领域文档**　沿用 [GLOSSARY.md](GLOSSARY.md) 的术语，涉及架构决策时查阅 [docs/adr/](docs/adr/)。维护方式见[领域文档指引](docs/agents/domain.md)。
- **任务跟踪**　规格和工单默认使用本地 `.scratch/<feature-slug>/` 下的 Markdown 文件。目录结构和状态值见[工单约定](docs/agents/issue-tracker.md)与[分类标签](docs/agents/triage-labels.md)。
