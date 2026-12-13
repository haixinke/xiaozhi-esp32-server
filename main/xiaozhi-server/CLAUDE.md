# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## 项目概述

本项目是 **xiaozhi-esp32-server**，一个面向 ESP32 智能设备的 Python 语音助手后端服务器。它对外提供 WebSocket 端点用于实时音频对话，以及 HTTP 端点用于 OTA 固件升级和视觉分析。

## 常用命令

- **运行服务器**：`python app.py`
- **安装依赖**：`pip install -r requirements.txt`
- **运行性能基准测试**：`python performance_tester.py`
- **运行测试**：`venv/bin/python -m pytest tests/`（pytest 未装进 venv 时需先 `pip install pytest`）

`tests/` 下有 pytest 用例（`content_safety/`、`tts/`），无 pytest.ini/conftest.py，从本目录运行即可。注意 `tests/content_safety/test_aliyun_provider.py` 依赖阿里云 SDK，本地未装时 collection 报错，可用 `--ignore=tests/content_safety/test_aliyun_provider.py` 跳过；`test_chat_integration.py` 与 `test_provider_factory.py` 存在既有失败，非新改动引入。

## 架构

### 双服务模式

`app.py` 启动两个并行的 asyncio 服务：

1. **WebSocketServer** (`core/websocket_server.py`，默认端口 `8000`) —— 处理来自 ESP32 设备的持久 WebSocket 连接。每个连接都会分配一个独立的 `ConnectionHandler` 实例。
2. **SimpleHttpServer** (`core/http_server.py`，默认端口 `8003`) —— 一个 aiohttp 应用，提供：
   - `/xiaozhi/ota/` —— OTA 固件元数据和 `.bin` 下载端点
   - `/mcp/vision/explain` —— 视觉分析端点

### Provider 模式

服务器围绕 Provider 模式构建语音 AI 流水线组件。所有 Provider 位于 `core/providers/` 下，并通过 `core/utils/` 中的工厂函数实例化（`asr.py`、`tts.py`、`llm.py`、`vad.py`、`intent.py`、`memory.py`）。

| 组件 | 基类 | 工厂函数 | 在 `config.yaml` 中的配置键 |
|-----------|------------|---------|-------------------------------|
| ASR | `ASRProviderBase` | `asr.create_instance()` | `selected_module.ASR` |
| TTS | `TTSProviderBase` | `tts.create_instance()` | `selected_module.TTS` |
| LLM | `LLMProviderBase` | `llm.create_instance()` | `selected_module.LLM` |
| VAD | `VADProviderBase` | `vad.create_instance()` | `selected_module.VAD` |
| Intent | `IntentProviderBase` | `intent.create_instance()` | `selected_module.Intent` |
| Memory | `MemoryProviderBase` | `memory.create_instance()` | `selected_module.Memory` |

模块在 `core/utils/modules_initialize.py` 中按需懒加载初始化。

### 连接生命周期

`ConnectionHandler` (`core/connection.py`) 是每台设备的状态机。它负责管理：
- 音频 I/O 队列和线程
- TTS 文本/音频队列及句子切分
- 对话历史 (`core/utils/dialogue.py`)
- 通过 `UnifiedToolHandler` 执行工具/函数调用
- 认证和设备绑定状态

### 消息处理

通过 WebSocket 接收的文本消息由 `TextMessageHandlerRegistry` (`core/handle/textMessageHandlerRegistry.py`) 分发。支持的消息类型包括 `hello`、`listen`、`abort`、`iot`、`mcp`、`server`、`ping`。

音频消息的流转路径为：`receiveAudioHandle.py` → ASR Provider → 意图识别 → LLM Provider → TTS Provider → `sendAudioHandle.py`。

### 工具 / 函数

`plugins_func/` 实现了一个自动发现的函数注册表：
- `plugins_func.loadplugins.auto_import_modules("plugins_func.functions")` 会自动扫描并导入 `plugins_func/functions/` 下的所有模块
- 使用 `@register_function(name, desc, type=ToolType.X)` 装饰器来暴露新能力
- `UnifiedToolHandler` (`core/providers/tools/unified_tool_handler.py`) 负责协调 IoT 工具、MCP 工具、服务端插件以及服务端 MCP 工具

### 配置

**当前部署方式为全模块部署。** `data/.config.yaml` 配置 `manager-api.url`。聊天服务启动时从后端服务 `manager-api` 加载公共配置，设备接入时获取设备私有配置。记忆模型由设备私有配置下发，聊天服务按连接创建记忆 Provider。 [配置加载](config/config_loader.py) · [连接初始化](core/connection.py)

单模块模式在 `manager-api.url` 未配置时启用。聊天服务递归合并仓库里的 `config.yaml` 和本地的 `data/.config.yaml`，本地配置优先。

- 应用启动时必须存在 `data/.config.yaml` 文件
- 单模块模式下使用 `config.yaml` 的默认配置时，将 `data/.config.yaml` 的内容写为 `{}`
- 密钥、API Key 等敏感信息应配置在 `data/.config.yaml` 中，不要提交到版本控制
- `data/.config.yaml` 已加入 `.gitignore`，不会被 git 跟踪

### 关键目录

- `core/` —— 服务器逻辑、Provider、消息处理器、工具类
- `config/` —— 配置加载、日志设置、智控台 API 客户端
- `plugins_func/functions/` —— 自动发现的工具函数
- `performance_tester/` —— ASR/LLM/TTS 的独立基准测试脚本
- `tests/` —— pytest 用例（`content_safety/` 内容安全、`tts/` 语音文本处理）
- `models/` —— 本地模型文件（例如 `SenseVoiceSmall`）

## 依赖与环境

- 推荐 Python 版本：**3.12**
- `requirements.txt` 中固定了较重的 ML 依赖：`torch==2.2.2`、`funasr==1.2.7`、`sherpa_onnx==1.12.29`、`silero_vad==6.1.0`
- 使用 `loguru` 进行结构化日志记录
- 使用 `websockets` 作为设备通信协议，`aiohttp` 作为 HTTP 服务框架

### 数据库

本地开发环境的 **OceanBase** 通过 **Docker** 容器运行（容器名 `seekdb`），用于 PowerMem 记忆模块的向量存储和知识图谱存储（需要 pyobvector 客户端）。

### PowerMem SDK 源代码

调试 PowerMem SDK 层问题（存储、LLM、Embedding provider、用户画像提取）时，读完整源代码：`~/codes/github/powermem-1.1.0`（PowerMem v1.1.0）。
