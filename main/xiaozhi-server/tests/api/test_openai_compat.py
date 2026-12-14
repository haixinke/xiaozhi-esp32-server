"""POST /v1/chat/completions 的鉴权、参数校验和内容安全护栏测试。

不访问 manager-api 和真实 LLM：单模块配置 + 假 Provider。
"""
import json

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer

from core.api.openai_compat_handler import OpenAICompatHandler

API_KEY = "sk-test-key"
DEVICE_ID = "test-device-001"


class FakeLLM:
    """记录收到的 dialogue 和参数，按固定分片流式返回。"""

    def __init__(self, pieces=None, raises=None):
        self.pieces = pieces if pieces is not None else ["你好", "，", "我是小智。"]
        self.raises = raises
        self.calls = []

    def response(self, session_id, dialogue, **kwargs):
        self.calls.append({"session_id": session_id, "dialogue": dialogue, "kwargs": kwargs})
        if self.raises:
            raise self.raises
        yield from self.pieces


class FakeProvider:
    """按调用顺序返回预设判定，用于输入/输出拦截。"""

    def __init__(self, decisions=None):
        self.decisions = list(decisions or [])
        self.calls = []

    def check(self, direction, content, chat_id, session_id=None, done=False):
        from core.providers.content_safety import SafetyDecision, SafetyResult

        self.calls.append((direction.value, content, done))
        decision = self.decisions.pop(0) if self.decisions else SafetyDecision.ALLOW
        return SafetyResult(decision=decision)


def build_config(content_safety_provider=None, prompt=None, workers=None):
    open_api = {
        "keys": [{"key": API_KEY, "device_id": DEVICE_ID, "note": "评测密钥1"}],
        "cache_ttl_seconds": 60,
    }
    if workers is not None:
        open_api["workers"] = workers
    return {
        "log": {"log_level": "INFO", "log_dir": "tmp", "log_file": "test.log"},
        "open_api": open_api,
        "read_config_from_api": False,
        "LLM": {"FakeLLM": {"type": "fake", "model_name": "fake-model"}},
        "selected_module": {"LLM": "FakeLLM"},
        "prompt": prompt,
        "content_safety": {"mode": "enforce"},
        "system_error_response": "系统繁忙",
    }


def make_handler(monkeypatch, llm=None, provider=None, prompt=None, workers=None):
    handler = OpenAICompatHandler(
        build_config(content_safety_provider=provider, prompt=prompt, workers=workers)
    )
    monkeypatch.setattr(
        "core.api.openai_compat_handler.llm_factory.create_instance",
        lambda llm_type, config: llm or FakeLLM(),
    )
    if provider is not None:
        monkeypatch.setattr(handler, "_safety_provider", provider)
        monkeypatch.setattr(handler._input_gate, "_provider", provider)
    return handler


async def make_client(handler):
    app = web.Application()
    app.router.add_post("/v1/chat/completions", handler.handle_post)
    return TestClient(TestServer(app))


def payload(**overrides):
    body = {
        "model": "fake-model",
        "messages": [
            {"role": "system", "content": "你是助手"},
            {"role": "user", "content": "你好"},
        ],
    }
    body.update(overrides)
    return body


async def test_missing_key_returns_401(monkeypatch):
    handler = make_handler(monkeypatch)
    async with await make_client(handler) as client:
        response = await client.post("/v1/chat/completions", json=payload())
        body = await response.json()
    assert response.status == 401
    assert body["error"]["code"] == "invalid_api_key"


async def test_valid_request_returns_openai_shape(monkeypatch):
    llm = FakeLLM(["你好", "，我是小智。"])
    handler = make_handler(monkeypatch, llm=llm)
    async with await make_client(handler) as client:
        response = await client.post(
            "/v1/chat/completions",
            json=payload(temperature=0.6, top_p=0.9, max_tokens=128),
            headers={"Authorization": f"Bearer {API_KEY}"},
        )
        body = await response.json()

    assert response.status == 200
    assert body["object"] == "chat.completion"
    assert body["model"] == "fake-model"
    assert body["choices"][0]["message"]["content"] == "你好，我是小智。"
    assert body["choices"][0]["finish_reason"] == "stop"
    assert body["id"].startswith("chatcmpl-")
    # 超参透传到 Provider
    assert llm.calls[0]["kwargs"] == {
        "max_tokens": 128,
        "temperature": 0.6,
        "top_p": 0.9,
    }


async def test_stream_true_is_rejected(monkeypatch):
    handler = make_handler(monkeypatch)
    async with await make_client(handler) as client:
        response = await client.post(
            "/v1/chat/completions",
            json=payload(stream=True),
            headers={"Authorization": f"Bearer {API_KEY}"},
        )
        body = await response.json()
    assert response.status == 400
    assert body["error"]["code"] == "invalid_request_error"


async def test_stream_false_is_accepted(monkeypatch):
    handler = make_handler(monkeypatch)
    async with await make_client(handler) as client:
        response = await client.post(
            "/v1/chat/completions",
            json=payload(stream=False),
            headers={"Authorization": f"Bearer {API_KEY}"},
        )
    assert response.status == 200


@pytest.mark.parametrize(
    "messages",
    [
        [],
        "not-a-list",
        [{"role": "tool", "content": "x"}],
        [{"role": "user", "content": 123}],
    ],
)
async def test_invalid_messages_rejected(monkeypatch, messages):
    handler = make_handler(monkeypatch)
    async with await make_client(handler) as client:
        response = await client.post(
            "/v1/chat/completions",
            json={"messages": messages},
            headers={"Authorization": f"Bearer {API_KEY}"},
        )
    assert response.status == 400


async def test_input_blocked_returns_filter_message(monkeypatch):
    from core.providers.content_safety import SafetyDecision

    provider = FakeProvider([SafetyDecision.BLOCK])
    llm = FakeLLM()
    handler = make_handler(monkeypatch, llm=llm, provider=provider)
    async with await make_client(handler) as client:
        response = await client.post(
            "/v1/chat/completions",
            json=payload(),
            headers={"Authorization": f"Bearer {API_KEY}"},
        )
        body = await response.json()

    assert response.status == 200
    assert body["choices"][0]["finish_reason"] == "content_filter"
    assert llm.calls == []  # 入口拦截后不调用 LLM


async def test_output_blocked_returns_filter_message(monkeypatch):
    from core.providers.content_safety import SafetyDecision

    # 第一次是入口检查放行，第二次是出口检查命中拦截
    provider = FakeProvider([SafetyDecision.ALLOW, SafetyDecision.BLOCK])
    handler = make_handler(monkeypatch, provider=provider)
    async with await make_client(handler) as client:
        response = await client.post(
            "/v1/chat/completions",
            json=payload(),
            headers={"Authorization": f"Bearer {API_KEY}"},
        )
        body = await response.json()

    assert response.status == 200
    assert body["choices"][0]["finish_reason"] == "content_filter"


async def test_llm_failure_returns_500_without_leaking_details(monkeypatch):
    handler = make_handler(monkeypatch, llm=FakeLLM(raises=RuntimeError("内网地址 10.0.0.1")))
    async with await make_client(handler) as client:
        response = await client.post(
            "/v1/chat/completions",
            json=payload(),
            headers={"Authorization": f"Bearer {API_KEY}"},
        )
        body = await response.json()

    assert response.status == 500
    assert "10.0.0.1" not in json.dumps(body, ensure_ascii=False)


@pytest.mark.parametrize(
    "overrides",
    [
        {"temperature": 5},
        {"temperature": -0.1},
        {"temperature": "abc"},
        {"top_p": 9},
        {"top_p": -1},
        {"top_p": "abc"},
    ],
)
async def test_out_of_range_sampling_params_rejected(monkeypatch, overrides):
    """采样参数越界在接口层返回 400，而不是透传给上游变成 500。"""
    handler = make_handler(monkeypatch)
    async with await make_client(handler) as client:
        response = await client.post(
            "/v1/chat/completions",
            json=payload(**overrides),
            headers={"Authorization": f"Bearer {API_KEY}"},
        )
        body = await response.json()
    assert response.status == 400
    assert body["error"]["code"] == "invalid_request_error"


@pytest.mark.parametrize(
    "overrides",
    [{"temperature": 0}, {"temperature": 2}, {"top_p": 0}, {"top_p": 1}],
)
async def test_boundary_sampling_params_accepted(monkeypatch, overrides):
    handler = make_handler(monkeypatch)
    async with await make_client(handler) as client:
        response = await client.post(
            "/v1/chat/completions",
            json=payload(**overrides),
            headers={"Authorization": f"Bearer {API_KEY}"},
        )
    assert response.status == 200


async def test_system_prompt_prepended(monkeypatch):
    llm = FakeLLM()
    handler = make_handler(monkeypatch, llm=llm, prompt="你是蛋宝宝")
    async with await make_client(handler) as client:
        await client.post(
            "/v1/chat/completions",
            json=payload(),
            headers={"Authorization": f"Bearer {API_KEY}"},
        )

    dialogue = llm.calls[0]["dialogue"]
    assert dialogue[0]["role"] == "system"
    # 智能体提示词会套用 agent-base-prompt.txt 模板，原提示词应在其中
    assert "你是蛋宝宝" in dialogue[0]["content"]
    assert dialogue[-1] == {"role": "user", "content": "你好"}


@pytest.mark.parametrize(
    "configured, expected",
    [(None, 64), ("", 64), ("abc", 64), (0, 64), (-5, 64), (32, 32)],
)
def test_worker_count_falls_back_to_default(monkeypatch, configured, expected):
    """open_api.workers 非法时回落到默认值，避免线程池建不起来。"""
    handler = make_handler(monkeypatch, workers=configured)
    assert handler._executor._max_workers == expected
