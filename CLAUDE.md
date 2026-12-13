# CLAUDE.md

本文件为 Claude Code (claude.ai/code) 在本仓库中工作时提供指引。

## 项目概述

本项目是 **xiaozhi-esp32-server**，为 [xiaozhi-esp32](https://github.com/78/xiaozhi-esp32) 开源智能硬件项目提供的后端服务。它为 ESP32 设备提供实时语音 AI 助手服务器，由 `main/` 下的若干子项目组成。

> **不考虑的项目**：`main/digital-human/` 和 `main/manager-mobile/` 在任何情况下都不在本项目工作范围内，不要阅读、修改、构建或引用它们。

## 子项目

在本项目中，七个子项目有约定的简称：
- **聊天服务** → `main/xiaozhi-server/`
- **后端服务** → `main/manager-api/`
- **智控台** → `main/manager-web/`
- **蛋宝宝小程序** → `main/egg-miniprogram/`（已拆分为独立仓库，见下方说明）
- **UI静态项目** → `main/eggbabe-miniprogram/`
- **H5小游戏** → `main/games/`（嵌入蛋宝宝小程序的一系列 H5 小游戏）

| 子项目 | 语言 / 技术栈 | 端口 | 用途 |
|---|---|---|---|
| `main/xiaozhi-server/` | Python 3.10 | 8000 (WS), 8003 (HTTP) | AI 核心：语音流水线 (ASR → LLM → TTS)，WebSocket 设备连接 |
| `main/manager-api/` | Java 21 / Spring Boot 3.4.3 | 8002 (`/xiaozhi`) | 管理后台 REST API，设备注册，Python 服务端的配置来源 |
| `main/manager-web/` | Vue.js 2 / Vue CLI | 8001 (dev) | Web 管理控制台 ("智控台") |
| `main/egg-miniprogram/` | 微信小程序 (WXML/WXSS/JS) | — | "蛋宝宝"微信小程序：孵化类AI宠物（独立仓库，本仓库已忽略） |
| `main/eggbabe-miniprogram/` | 微信小程序 (WXML/WXSS/JS) | — | "蛋宝宝"微信小程序的UI静态设计项目，非实际运行 |

每个子项目的架构说明和常用命令见其目录下的 `CLAUDE.md`（`xiaozhi-server`、`manager-api`、`manager-web` 已有；`egg-miniprogram` 的 `CLAUDE.md` 在其独立仓库内；另见 `main/miniprogram/CLAUDE.md`）。

> **蛋宝宝小程序已拆分到独立仓库**：`main/egg-miniprogram/` 自 2026-12-13 起由独立 git 仓库管理，远端为 `https://github.com/haixinke/egg-miniprogram`（私有，`main` 分支），历史经 `git subtree split` 迁移。本仓库已通过 `.gitignore` 忽略该目录并取消跟踪。
> - 修改蛋宝宝小程序代码、提交与推送，一律在 `main/egg-miniprogram/` 内进行，远端是 `origin` = `egg-miniprogram`，**不要**提交到本仓库。
> - 本仓库的 `.gitignore` 对 `main/egg-miniprogram/` 的忽略是刻意为之，不要“修复”。
> - 本仓库历史（拆分前）仍保留旧的小程序文件，无需清理。

## 高层架构

```
ESP32 设备 ──WebSocket(实时音频)──► xiaozhi-server (Python AI 核心)
egg-miniprogram (蛋宝宝小程序) ──WebSocket(OTA 取凭证后直连,破壳后语音对话)──► xiaozhi-server
egg-miniprogram ──HTTP REST(领养/孵化/设备绑定)──► manager-api (Java Spring)
manager-api ──HTTP(运行时配置下发)──► xiaozhi-server
xiaozhi-server ──HTTP API──► 外部服务商 (LLM / TTS / ASR)
manager-api ──JDBC──► Oceanbase (业务库)
manager-api ──► Redis (缓存/会话)
xiaozhi-server ──PowerMem SDK──► Oceanbase (记忆: 向量/图谱存储)
```

模块角色：`xiaozhi-server` 语音流水线（ASR→LLM→TTS）；`manager-api` 管理后台 + 配置源；`egg-miniprogram` 客户端，两条链路（领养孵化走 manager-api，语音对话直连 xiaozhi-server）。

### 数据流 (语音交互)

ESP32 设备 → WebSocket → `receiveAudioHandle` → ASR → 意图识别 → LLM → TTS → `sendAudioHandle` → ESP32 设备

Python 服务端对所有 AI 流水线组件 (ASR、TTS、LLM、VAD、意图识别、记忆) 采用 **Provider 模式**。Provider 位于 `core/providers/`，通过 `core/utils/` 中的工厂函数实例化。

### 配置加载流程

`xiaozhi-server` 三层配置（`config.yaml` → `data/.config.yaml` → 远程 `manager-api`）细节见 `main/xiaozhi-server/CLAUDE.md`。Java API 向 Python 服务端暴露运行时配置，使管理控制台无需重启即可调整 AI 参数。

## 关键文件

| 文件 | 用途 |
|---|---|
| `main/xiaozhi-server/config.yaml` | 服务端基础配置 (已提交) |
| `main/xiaozhi-server/data/.config.yaml` | 本地覆盖配置和密钥 (gitignore，启动时必须存在) |
| `main/manager-api/src/main/resources/application-dev.yml` | Java 开发环境配置 (本地 RDS MySQL（容器 `powermem-rds-test`） / Redis) |
| `main/manager-web/vue.config.js` | Vue 构建配置，代理 `/xiaozhi` 到 `localhost:8002` |
| `main/manager-api/src/main/resources/db/changelog/db.changelog-master.yaml` | Liquibase 迁移日志 |

## 常用工具

| 工具 | 用途 |
|---|---|
| `main/xiaozhi-server/venv/bin/python scripts/db-query.py "SELECT ..."` | 查开发库（本地 RDS MySQL，容器 `powermem-rds-test`，端口 13306）。密码从 `application-dev.yml` 读取，**禁止**在命令行 inline DB 密码。仅只读语句 (SELECT/SHOW/DESCRIBE/DESC/EXPLAIN)。本机未装 mysql 客户端。 |
| `bash scripts/test-api.sh [TestClass]` | 跑 manager-api 测试。不传参=全模块；传类名（逗号分隔多类，或 `Class#method` 单方法）=单测。脚本已内置 `-DskipTests=false`（pom 默认跳过）和输出过滤，**优先于手写 `mvn test`**。 |


### Comment New Code

**所有新增代码需要添加注释。**

- 类、接口、枚举：添加 Javadoc 说明其职责与业务语义。
- 关键业务规则（概率、状态流转、并发幂等、边界条件等）：在对应代码处添加行内注释说明“为什么”，而非仅复述“做什么”。
- 注释使用简洁中文；不改动既有逻辑，注释不得泄露密钥、token 等敏感信息。


## graphify

本项目在 `graphify-out/` 维护了代码知识图谱（用法由 PreToolUse hook 强制执行）。`graphify-out/` 不入库，本地按需生成；修改代码后运行 `graphify update .` 保持本地图谱最新（AST-only，无 API 成本）。

**定位概念先查图**：要找出某个业务概念、字段、URL、常量属于哪个文件/类时，先 `graphify query "<概念>"` 拿到候选文件和行号，再按图读文件。比直接 `rg` 全文搜索通常省一半以上的工具调用。

**不跟踪**：`graphify-out/` 已加入 `.gitignore`，图谱产物不提交、不随仓库分发；clone 或换机器后首次使用前需本地跑一次 `graphify update .` 生成。

## IDE diagnostics 判别规则

`<new-diagnostics>` 通道会推送 IDE 实时诊断，其中相当比例是索引噪音而非真实代码问题。按下述规则判别，避免反复重新推理：

- **Lombok 索引滞后**：Java 文件报 `method undefined` / `constructor undefined` / `blank final field not initialized`，且该类用了 `@Data` / `@Builder` / `@RequiredArgsConstructor` 等 Lombok 注解 → 是 IDE 未识别 Lombok 生成代码的索引滞后，**不是真实编译错误**。
- **Worktree 噪音**：路径含 `.worktrees/`、`ws-`（如 `ws-impl-01-*`、`xiao-impl-03`）的文件报 `non-project file, only syntax errors are reported` → 是 IDE 未把这些 worktree 当项目加载，**永远对主会话不可执行**，直接忽略。
- **行动前必须验证**：怀疑是索引噪音时，先跑 `cd main/manager-api && mvn -q compile` 或对应模块的编译命令确认。`mvn` 通过即为噪音；`mvn` 失败才按真实错误处理。不要凭诊断文本直接改代码。

## Agent skills

### Issue tracker

Issues 跟踪在本地 `.scratch/` 下的 markdown 文件（单人维护，不走 GitHub Issues）。See `docs/agents/issue-tracker.md`.

### Triage labels

默认五角色同名标签：`needs-triage` / `needs-info` / `ready-for-agent` / `ready-for-human` / `wontfix`。See `docs/agents/triage-labels.md`.

### Domain docs

单上下文布局：根 `GLOSSARY.md` + `docs/adr/`（按需懒创建）。See `docs/agents/domain.md`.

