"""OpenAI 兼容的同步对话接口。

设备和小程序走 WebSocket 语音链路，一次问答的文本要从 TTS 分句消息里拼；
评测方需要一次 HTTPS 请求直接拿到完整文本回复，并能按 API Key 追溯所使用的
智能体配置。本接口复用智能体的私有配置（/config/agent-models）、LLM Provider
工厂和内容安全双护栏，但不实例化 ASR/TTS/VAD。

接口固定为同步返回：流式结果在服务端聚合成整段文本后再返回。
"""

import asyncio
import inspect
import json
import time
import uuid
from concurrent.futures import ThreadPoolExecutor

from aiohttp import web

from config.config_loader import (
    DeviceBindException,
    DeviceNotFoundException,
    get_private_config_from_api,
)
from config.logger import setup_logging
from core.api.base_handler import BaseHandler
from core.content_safety import ContentSafetyContext, ContentSafetyGate, OutputSafetyGate
from core.utils import llm as llm_factory
from core.utils.content_safety import create_content_safety_provider
from core.utils.prompt_manager import PromptManager

TAG = __name__

DEFAULT_CACHE_TTL_SECONDS = 300
DEFAULT_WORKERS = 64
ALLOWED_ROLES = ("system", "user", "assistant")


class AgentConfigError(Exception):
    """密钥指向的智能体没有可用的 LLM 配置。"""


class OpenAICompatHandler(BaseHandler):
    def __init__(self, config: dict):
        # 不走 BaseHandler.__init__：它调用 setup_logging() 时会尝试 asyncio.run(load_config())，
        # 而本处理器在工作线程和测试的事件循环里都会用到，直接复用传入的配置更稳妥
        self.config = config
        self.logger = setup_logging(config)
        settings = config.get("open_api") or {}
        self._keys = self._build_key_index(settings.get("keys"))
        self._cache_ttl = self._read_ttl(settings.get("cache_ttl_seconds"))
        # 单请求会占住一个线程跑完「入口护栏 + LLM + 出口护栏」（约 1.3 秒），
        # 事件循环默认线程池按 CPU 核数生成，会把并发压到 10 余个、
        # 达不到文档承诺的 20 QPS，因此这里用独立线程池承载请求
        self._executor = ThreadPoolExecutor(
            max_workers=self._read_workers(settings.get("workers")),
            thread_name_prefix="openai-compat",
        )
        # device_id -> (过期时间, LLM 实例, 系统提示词, 模型名)
        self._cache = {}
        self._safety_provider = create_content_safety_provider(config)
        # 入口护栏无状态，可复用；出口护栏按请求建，保存分片状态
        self._input_gate = ContentSafetyGate(
            self._safety_provider, config, self.logger.bind(tag=TAG).info
        )
        if not self._keys:
            self.logger.bind(tag=TAG).warning(
                "open_api.keys 为空，/v1/chat/completions 无法鉴权"
            )

    @staticmethod
    def _read_ttl(value) -> int:
        try:
            ttl = int(value)
        except (TypeError, ValueError):
            return DEFAULT_CACHE_TTL_SECONDS
        return ttl if ttl > 0 else DEFAULT_CACHE_TTL_SECONDS

    @staticmethod
    def _read_workers(value) -> int:
        try:
            workers = int(value)
        except (TypeError, ValueError):
            return DEFAULT_WORKERS
        return workers if workers > 0 else DEFAULT_WORKERS

    @staticmethod
    def _build_key_index(entries) -> dict:
        """把配置中的密钥列表转成 key -> {device_id, note} 的索引。"""
        index = {}
        for entry in entries or []:
            if not isinstance(entry, dict):
                continue
            key = str(entry.get("key") or "").strip()
            device_id = str(entry.get("device_id") or "").strip()
            if key and device_id:
                index[key] = {"device_id": device_id, "note": str(entry.get("note") or "")}
        return index

    def _authorize(self, authorization: str):
        """解析 Bearer 密钥并返回对应条目，失败返回 None。"""
        if not authorization.startswith("Bearer "):
            return None
        return self._keys.get(authorization[7:].strip())

    async def handle_post(self, request):
        started = time.monotonic()
        request_id = "chatcmpl-" + uuid.uuid4().hex

        entry = self._authorize(request.headers.get("Authorization", ""))
        if entry is None:
            return self._error(401, "无效的 API 密钥", "invalid_api_key")

        try:
            payload = await request.json()
        except (json.JSONDecodeError, ValueError):
            return self._error(400, "请求体必须是合法的 JSON", "invalid_request_error")
        if not isinstance(payload, dict):
            return self._error(400, "请求体必须是 JSON 对象", "invalid_request_error")
        # 只拒绝明确的流式请求，兼容 "false" / null 这类客户端写法
        stream_flag = payload.get("stream")
        if stream_flag is True or str(stream_flag).lower() == "true":
            return self._error(
                400, "暂不支持 stream=true，请使用同步返回", "invalid_request_error"
            )

        messages, error = self._normalize_messages(payload.get("messages"))
        if error:
            return self._error(400, error, "invalid_request_error")

        options, error = self._normalize_options(payload)
        if error:
            return self._error(400, error, "invalid_request_error")

        device_id = entry["device_id"]
        try:
            agent = await self._load_agent(device_id)
        except AgentConfigError as exc:
            self.logger.bind(tag=TAG).error(
                f"request_id={request_id} device={device_id} 配置不可用: {exc}"
            )
            return self._error(503, "该密钥绑定的智能体配置不可用", "agent_unavailable")
        except (DeviceNotFoundException, DeviceBindException):
            self.logger.bind(tag=TAG).error(
                f"request_id={request_id} device={device_id} 设备不存在或未绑定"
            )
            return self._error(503, "该密钥绑定的测试设备不可用", "agent_unavailable")

        try:
            # 用接口专用线程池，避免与语音链路的默认池争用
            loop = asyncio.get_running_loop()
            result = await loop.run_in_executor(
                self._executor, self._generate, agent, messages, options, request_id
            )
        except Exception as exc:
            # 异常信息可能带上游地址或凭据，不返回给调用方
            self.logger.bind(tag=TAG).error(
                f"request_id={request_id} device={device_id} 生成失败: {type(exc).__name__}"
            )
            return self._error(500, "服务内部错误", "server_error")

        elapsed_ms = int((time.monotonic() - started) * 1000)
        # 不记录对话内容，只留可追溯的标识和统计
        self.logger.bind(tag=TAG).info(
            f"request_id={request_id} device={device_id} "
            f"chars={len(result['content'])} elapsed_ms={elapsed_ms} "
            f"blocked={result['blocked']} finish={result['finish_reason']}"
        )

        response = web.json_response(
            {
                "id": request_id,
                "object": "chat.completion",
                "created": int(time.time()),
                "model": result["model"],
                "choices": [
                    {
                        "index": 0,
                        "message": {"role": "assistant", "content": result["content"]},
                        "finish_reason": result["finish_reason"],
                    }
                ],
                # 聚合模式下拿不到供应商的 token 统计，显式返回 null 而不是 0
                "usage": None,
            }
        )
        self._add_cors_headers(response)
        return response

    async def _load_agent(self, device_id: str):
        """取智能体配置并缓存，避免每个请求都请求一次 manager-api。"""
        cached = self._cache.get(device_id)
        if cached and cached[0] > time.monotonic():
            return cached[1]

        private_config = {}
        if self.config.get("read_config_from_api"):
            private_config = await get_private_config_from_api(
                self.config, device_id, device_id
            )
        agent = await asyncio.get_running_loop().run_in_executor(
            self._executor, self._build_agent, private_config, device_id
        )
        self._cache[device_id] = (time.monotonic() + self._cache_ttl, agent)
        return agent

    def _build_agent(self, private_config: dict, device_id: str):
        """按私有配置实例化 LLM 并渲染系统提示词。"""
        llm_configs = private_config.get("LLM") or self.config.get("LLM") or {}
        selected = (private_config.get("selected_module") or {}).get(
            "LLM"
        ) or (self.config.get("selected_module") or {}).get("LLM")
        if not selected or selected not in llm_configs:
            raise AgentConfigError("未配置默认 LLM")

        provider_config = llm_configs[selected]
        llm_type = provider_config.get("type") or selected
        client = llm_factory.create_instance(llm_type, provider_config)

        prompt = private_config.get("prompt") or self.config.get("prompt")
        if prompt:
            # 纯文本接口不启用表情符号，其余约束与语音链路一致
            prompt = PromptManager(self.config).get_quick_prompt(
                prompt, device_id=device_id, emoji_enabled=False
            )

        return {
            "llm": client,
            "prompt": prompt,
            "model": provider_config.get("model_name") or selected,
        }

    def _generate(self, agent, messages, options, request_id):
        """在工作线程中执行：入口护栏 -> LLM -> 出口护栏。"""
        context = ContentSafetyContext(chat_id=uuid.uuid4().hex)
        last_user = self._last_user_message(messages)

        crisis = False
        if last_user:
            input_result = self._input_gate.check_input(last_user, context)
            if input_result.blocked:
                return self._blocked_result(
                    self._input_gate.input_block_message(), agent["model"]
                )
            crisis = input_result.crisis

        dialogue = []
        if agent["prompt"]:
            dialogue.append({"role": "system", "content": agent["prompt"]})
        dialogue.extend(messages)

        reply = self._call_llm(agent["llm"], request_id, dialogue, options)

        output_gate = OutputSafetyGate(
            self._safety_provider,
            self.config,
            context,
            request_id,
            audit_log=self.logger.bind(tag=TAG).info,
        )
        fed = output_gate.feed(reply)
        released = list(fed.released_parts)
        blocked = fed.blocked
        if not blocked:
            finished = output_gate.finish()
            released.extend(finished.released_parts)
            blocked = finished.blocked
        if blocked:
            message = (
                self._input_gate.crisis_output_fallback()
                if crisis
                else output_gate.output_block_message()
            )
            return self._blocked_result(message, agent["model"])

        return {
            "content": "".join(released),
            "model": agent["model"],
            "finish_reason": "stop",
            "blocked": False,
        }

    @staticmethod
    def _blocked_result(content: str, model: str) -> dict:
        return {
            "content": content,
            "model": model,
            "finish_reason": "content_filter",
            "blocked": True,
        }

    @staticmethod
    def _call_llm(client, session_id: str, dialogue: list, options: dict) -> str:
        """聚合同步流式输出；不支持超参的 Provider 忽略可选参数。"""
        kwargs = {key: value for key, value in options.items() if value is not None}
        if not _accepts_var_kwargs(client.response):
            kwargs = {}
        return "".join(part for part in client.response(session_id, dialogue, **kwargs) if part)

    @staticmethod
    def _normalize_messages(raw):
        if not isinstance(raw, list) or not raw:
            return None, "messages 必须是非空数组"
        messages = []
        for item in raw:
            if not isinstance(item, dict):
                return None, "messages 中的每一项必须是对象"
            role = item.get("role")
            content = item.get("content")
            if role not in ALLOWED_ROLES:
                return None, f"不支持的 role: {role}"
            if not isinstance(content, str):
                return None, "content 必须是字符串"
            messages.append({"role": role, "content": content})
        return messages, None

    @staticmethod
    def _last_user_message(messages):
        for message in reversed(messages):
            if message["role"] == "user" and message["content"].strip():
                return message["content"]
        return None

    @staticmethod
    def _normalize_options(payload):
        """校验可选采样参数，超范围直接返回 400，避免透传给上游变成 500。"""
        options = {
            "max_tokens": OpenAICompatHandler._positive_int(payload.get("max_tokens")),
        }
        for name, upper in (("temperature", 2.0), ("top_p", 1.0)):
            raw = payload.get(name)
            if raw is None:
                options[name] = None
                continue
            value = OpenAICompatHandler._number(raw)
            if value is None or not 0 <= value <= upper:
                return None, f"{name} 必须是 0-{upper:g} 之间的数字"
            options[name] = value
        return options, None

    @staticmethod
    def _positive_int(value):
        try:
            number = int(value)
        except (TypeError, ValueError):
            return None
        return number if number > 0 else None

    @staticmethod
    def _number(value):
        try:
            return float(value)
        except (TypeError, ValueError):
            return None

    def _error(self, status: int, message: str, code: str):
        response = web.json_response(
            {
                "error": {
                    "message": message,
                    "type": "invalid_request_error" if status < 500 else "server_error",
                    "code": code,
                }
            },
            status=status,
        )
        self._add_cors_headers(response)
        return response


def _accepts_var_kwargs(method) -> bool:
    """判断 Provider 的 response 是否接受 **kwargs。"""
    try:
        parameters = inspect.signature(method).parameters.values()
    except (TypeError, ValueError):
        return False
    return any(p.kind is inspect.Parameter.VAR_KEYWORD for p in parameters)
