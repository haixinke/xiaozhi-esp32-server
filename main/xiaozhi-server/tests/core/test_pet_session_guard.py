"""旧版小程序设备宠物会话守卫：宠物被逻辑删除后旧会话按不活跃处理。"""

import asyncio
import importlib
import json
from types import SimpleNamespace

import pytest


class _FakeLogger:
    def bind(self, **_kwargs):
        return self

    def info(self, *_args, **_kwargs):
        pass

    def warning(self, *_args, **_kwargs):
        pass

    def debug(self, *_args, **_kwargs):
        pass

    def error(self, *_args, **_kwargs):
        pass


class _FakeWebSocket:
    def __init__(self):
        self.sent = []

    async def send(self, payload):
        self.sent.append(payload)


def _conn(module):
    conn = module.ConnectionHandler.__new__(module.ConnectionHandler)
    conn.logger = _FakeLogger()
    conn.device_id = "dev-old"
    conn.pet_session_guard = True
    conn.stop_event = asyncio.Event()
    conn.websocket = _FakeWebSocket()
    conn.closed = []
    conn.first_activity_time = 0.0
    conn.last_activity_time = 0.0
    conn.timeout_seconds = 1000
    conn.need_bind = False

    async def fake_close(ws=None):
        conn.closed.append(True)

    conn.close = fake_close
    return conn


def test_pet_session_guard_private_config_flag_is_loaded(monkeypatch):
    module = importlib.import_module("core.connection")
    conn = module.ConnectionHandler.__new__(module.ConnectionHandler)
    conn.config = {}
    conn.common_config = {}
    conn.executor = None
    conn.loop = None
    conn.logger = _FakeLogger()
    conn.headers = {"device-id": "dev-old", "client-id": "dev-old"}
    conn.need_bind = False
    conn.read_config_from_api = True
    conn.bind_completed_event = asyncio.Event()

    async def fake_private(*_args, **_kwargs):
        return {"pet_session_guard": True}

    monkeypatch.setattr(module, "get_private_config_from_api", fake_private)
    asyncio.run(conn._initialize_private_config_async())
    assert conn.pet_session_guard is True


def test_check_pet_session_active_returns_false_only_on_explicit_false(monkeypatch):
    module = importlib.import_module("config.manage_api_client")

    class FakeInstance:
        def __init__(self, result):
            self.result = result
            self.calls = []

        async def _execute_async_request(self, method, endpoint, **kwargs):
            self.calls.append((method, endpoint, kwargs))
            if isinstance(self.result, Exception):
                raise self.result
            return self.result

    async def run(result):
        instance = FakeInstance(result)
        monkeypatch.setattr(module.ManageApiClient, "_get_instance", classmethod(lambda cls: instance))
        value = await module.check_pet_session_active("dev-old")
        return value, instance.calls

    value, calls = asyncio.run(run(False))
    assert value is False
    assert calls[0][0] == "GET"
    assert calls[0][1] == "/config/pet-session/active"
    assert calls[0][2]["headers"] == {"device-id": "dev-old"}

    assert asyncio.run(run(True))[0] is True
    # 接口异常/不可用时保持会话，避免误踢
    assert asyncio.run(run(RuntimeError("boom")))[0] is True


def test_timeout_loop_closes_old_pet_session_when_inactive(monkeypatch):
    module = importlib.import_module("core.connection")
    conn = _conn(module)

    async def fake_active(self):
        return False

    monkeypatch.setattr(module.ConnectionHandler, "_is_pet_session_active", fake_active)
    # 将休眠缩短，循环在关闭后自行退出
    real_sleep = asyncio.sleep

    async def fast_sleep(_seconds):
        await real_sleep(0)

    monkeypatch.setattr(module.asyncio, "sleep", fast_sleep)
    asyncio.run(conn._check_timeout())
    assert conn.closed == [True]
    assert conn.stop_event.is_set()


def test_timeout_loop_keeps_active_pet_session(monkeypatch):
    module = importlib.import_module("core.connection")
    conn = _conn(module)

    async def fake_active(self):
        return True

    calls = {"n": 0}

    async def fake_sleep(_seconds):
        calls["n"] += 1
        if calls["n"] >= 2:
            conn.stop_event.set()

    monkeypatch.setattr(module.ConnectionHandler, "_is_pet_session_active", fake_active)
    monkeypatch.setattr(module.asyncio, "sleep", fake_sleep)
    asyncio.run(conn._check_timeout())
    assert conn.closed == []
