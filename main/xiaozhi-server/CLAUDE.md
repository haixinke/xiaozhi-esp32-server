# CLAUDE.md

聊天服务的全局规范统一维护在本文件中，适用于 Claude Code、Codex 等工具。新增或修改规范时只更新本文件，`AGENTS.md` 仅保留指向本文件的指引。

同时遵循[仓库根目录指引](../../AGENTS.md)。除非任务涉及多个项目，均在 `main/xiaozhi-server/` 下工作。更新环境和命令说明时，请核对当前的 Dockerfile、依赖清单和测试配置。

## 本地开发

使用 Python 3.12、FFmpeg 和 Opus。以下命令在本目录的同一虚拟环境中执行。按需启用本地 ASR 时，先核对 `requirements.txt` 中对应模型的可选依赖。

| 操作 | 命令 |
| --- | --- |
| 安装运行依赖 | `python -m pip install -r requirements.txt` |
| 安装测试依赖 | `python -m pip install -r requirements-dev.txt` |
| 启动聊天服务 | `python app.py` |
| 运行测试 | `python -m pytest tests/` |
| 手动性能测试 | `python performance_tester.py` |
| 构建本地镜像 | `docker build -t xiaozhi-server:local .` |

`docker compose up -d` 使用已发布的镜像。验证本地源码改动时，请构建并运行本地镜像。

## 配置与服务入口

启动前准备已被 Git 忽略的 `data/.config.yaml`。不要留空，空 YAML 可能解析为 `None`。禁止提交密钥、密码、令牌、私有端点、本地模型凭据或真实用户数据，示例配置使用占位值。

[配置加载器](config/config_loader.py) 根据本地文件中的 `manager-api.url` 选择模式。[HTTP 服务](core/http_server.py) 按模式注册路由。

| 模式 | 配置来源 | 该模式专有的 HTTP 路由 |
| --- | --- | --- |
| 全模块（当前部署） | 参考 `config_from_api.yaml` 设置管理端地址和密钥，不要混入本地 `selected_module`。启动时从 `manager-api` 获取公共配置，设备接入时获取私有配置。 | `GET /internal/shared-mcp/catalog` |
| 单模块 | 不设置 `manager-api.url`。本地配置递归覆盖 `config.yaml`，使用默认值时写入 `{}`。 | `/xiaozhi/ota/` 和 `/xiaozhi/ota/download/{filename}`，下载仅限 `data/bin/` 下的固件。 |

[app.py](app.py) 并行启动 WebSocket 和 HTTP 服务。WebSocket 默认端口为 `8000`（`server.port`），设备和蛋宝宝小程序通过 `/xiaozhi/v1/` 接入。HTTP 默认端口为 `8003`（`server.http_port`），设为 `0` 时关闭。两种模式都支持视觉分析接口 `/mcp/vision/explain`。

## 代码导航

- **连接与初始化**　[WebSocketServer](core/websocket_server.py) 按公共配置初始化共享组件，处理连接鉴权，为每个连接创建独立的 [ConnectionHandler](core/connection.py)。排查设备配置差异时，先看 `_initialize_private_config_async()` 如何应用私有配置，再看 `_initialize_components()` 如何初始化 TTS、ASR、记忆和意图等组件。
- **文本消息**　[textHandle.py](core/handle/textHandle.py) 将消息交给 `TextMessageProcessor`，由它按消息类型查询[处理器注册表](core/handle/textMessageHandlerRegistry.py)。新增消息类型时同步检查 `core/handle/textHandler/` 中的处理器和注册项。
- **语音对话**　[receiveAudioHandle.py](core/handle/receiveAudioHandle.py) 的 `handleAudioMessage()` 执行 VAD 并将音频交给 ASR。`startToChat()` 检查输入内容并处理意图，未被意图处理器接管的请求进入 `ConnectionHandler.chat()`。排查语音回复时检查 TTS 和 [sendAudioHandle.py](core/handle/sendAudioHandle.py)。
- **Provider**　实现在 `core/providers/`，工厂在 `core/utils/`。从 [modules_initialize.py](core/utils/modules_initialize.py) 追踪 `selected_module` 对应的组件。视觉模型和内容安全分别查看 [vllm.py](core/utils/vllm.py) 和 [content_safety.py](core/utils/content_safety.py)。
- **工具与插件**　[UnifiedToolHandler](core/providers/tools/unified_tool_handler.py) 协调工具调用。服务自动导入 `plugins_func/functions/` 下的插件，新插件沿用 [register_function](plugins_func/register.py) 装饰器注册。
- **PowerMem**　先核对连接实际选用的记忆配置，再查 [PowerMem 适配器](core/providers/memory/powermem/powermem.py)。使用 `rds_mysql` 时检查[后端注册](core/providers/memory/powermem/rds_mysql.py)。需要本地 SeekDB 时运行 `docker compose -f docker-compose-oceanbase.yml up -d`。排查 SDK 内部行为时，查阅与 `requirements.txt` 所固定版本一致的源码。

## 开发与验证

- 扩展 Provider 时遵循已有基类、工厂和注册方式，将行为封装在对应的 Provider 内，避免在调用方添加特例。
- 保持异步路径非阻塞，避免在事件循环中执行阻塞式文件读写、网络请求或密集计算。
- 除非任务明确涉及，不修改运行时生成的目录、日志、模型文件、缓存和临时数据。提交的配置、测试、脚本和文档中避免使用个人绝对路径。分享日志前先脱敏。
- pytest 配置见 `pyproject.toml` 和 `tests/conftest.py`。局部逻辑变更优先在现有测试框架中补充并运行针对性用例。
- 服务行为用最小可行的本地运行或定向手动检查验证。若依赖外部服务或密钥，记录实际执行的手动步骤和未验证项。`test_volmem0_api.py` 含占位配置，仅用于手动网络检查。
