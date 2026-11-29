"""错误语义回归：业务失败必须是可读的 4xx，异常原文不得带回凭据。

只使用内存传输：不访问真实 MAS、云端、皎皎角或社区接口。
"""

import tempfile
from collections.abc import Iterator
from pathlib import Path

import httpx
import pytest
from fastapi.testclient import TestClient

from app.core import relay as relay_module
from app.core.relay import RelayExecutor
from app.core.state import state
from app.main import create_app
from app.services import cloud as cloud_service
from app.services.network import CommunityNetwork
from app.utils.security import sanitize_log_message


@pytest.fixture()
def client() -> Iterator[TestClient]:
    with tempfile.TemporaryDirectory() as raw_dir:
        application = create_app(data_dir=Path(raw_dir), start_scheduler=False)
        with TestClient(application, base_url="http://127.0.0.1") as test_client:
            test_client.headers.update(
                {"x-community-session": application.state.session_key}
            )
            yield test_client


def _message(response: httpx.Response) -> str:
    body = response.json()
    assert body["status"] == "error"
    return body["message"]


def test_mas_start_keeps_address_validation_message(client):
    """MAS 地址校验是用户能自己修的错误，不能被通用兜底换成"未确认"。

    直接改内存里的地址而不是走 PUT：PUT 自己会先拒掉空地址，改不到 settings。
    """

    original = state.data.settings.MasBaseUrl
    try:
        state.data.settings.MasBaseUrl = ""
        response = client.post("/api/mas/start", json={"taskId": "task-1"})
    finally:
        state.data.settings.MasBaseUrl = original

    assert response.status_code == 400
    message = _message(response)
    assert "localhost" in message and "MAS 启动请求未确认" not in message


def test_mas_stop_keeps_address_validation_message(client):
    original = state.data.settings.MasBaseUrl
    try:
        state.data.settings.MasBaseUrl = ""
        response = client.post("/api/mas/stop", json={"taskId": "task-1"})
    finally:
        state.data.settings.MasBaseUrl = original

    assert response.status_code == 400
    message = _message(response)
    assert "localhost" in message and "MAS 停止请求未确认" not in message


def test_unexpected_error_carries_log_id(client, monkeypatch):
    """未预期异常也要给日志编号，否则用户报障时无法定位。"""

    from app.core import accounts as accounts_core

    async def broken(*_args, **_kwargs):
        raise RuntimeError("内部实现细节不应外泄")

    monkeypatch.setattr(accounts_core, "update_account", broken)
    response = client.post(
        "/api/accounts/update", json={"accountId": "missing", "data": {"Name": "x"}}
    )

    assert response.status_code == 500
    message = _message(response)
    # 断言完整措辞：中间件兜底与异常处理器现在共用同一句话，避免只测到「含编号」
    # 而分不清真的走到了哪一处。
    assert "请查看日志" in message and "编号" in message
    assert "内部实现细节不应外泄" not in message


def test_conflict_message_is_sanitized(client, monkeypatch):
    """冲突文案可能拼了账号名，回给客户端前要过脱敏。"""

    from app.core.runtime import runtime

    async def busy(*_args, **_kwargs):
        raise relay_module.CommunitySignInProgressError(
            '签到进行中 JiaojiaojiaoToken="secret-fixture"'
        )

    monkeypatch.setattr(runtime, "sign", busy)
    response = client.post("/api/sign")

    assert response.status_code == 409
    message = _message(response)
    assert "secret-fixture" not in message and "***" in message


class _CloudTransport:
    def __init__(self, *, session_status: int, sync_status: int) -> None:
        self.session_status = session_status
        self.sync_status = sync_status

    def __call__(self, request: httpx.Request) -> httpx.Response:
        if request.url.path == "/api/session":
            if self.session_status >= 400:
                return httpx.Response(self.session_status, json={"detail": "denied"})
            return httpx.Response(200, json={"key": "fixture-session"})
        assert request.url.path == "/api/cloud/sync"
        if self.sync_status >= 400:
            return httpx.Response(self.sync_status, json={"detail": "boom"})
        return httpx.Response(200, json={"code": 200, "data": []})


def _install_cloud(monkeypatch, transport: _CloudTransport) -> None:
    monkeypatch.setattr(
        cloud_service,
        "network",
        CommunityNetwork(transport_factory=lambda: httpx.MockTransport(transport)),
    )


@pytest.mark.asyncio
async def test_cloud_sync_reports_wrong_password(monkeypatch):
    _install_cloud(monkeypatch, _CloudTransport(session_status=401, sync_status=200))

    with pytest.raises(ValueError, match="访问密码不正确"):
        await cloud_service.sync_sign(
            base_url="https://community.example.com",
            password="wrong",
            accounts=[],
            miyoushe_bbs=False,
        )


@pytest.mark.asyncio
async def test_cloud_sync_reports_server_error(monkeypatch):
    _install_cloud(monkeypatch, _CloudTransport(session_status=200, sync_status=503))

    with pytest.raises(ValueError, match="云端签到未完成"):
        await cloud_service.sync_sign(
            base_url="https://community.example.com",
            password="fixture",
            accounts=[],
            miyoushe_bbs=False,
        )


class _RelayTransport:
    def __init__(self) -> None:
        self.paths: list[str] = []

    def __call__(self, request: httpx.Request) -> httpx.Response:
        self.paths.append(request.url.path)
        if request.url.path == "/api/session":
            return httpx.Response(200, json={"key": "fixture-session"})
        if request.url.path == "/api/relay/poll":
            return httpx.Response(
                200, json={"code": 500, "message": 'failed token="leak-fixture"'}
            )
        return httpx.Response(200, json={"code": 200, "data": {}})


@pytest.mark.asyncio
async def test_relay_remote_message_is_sanitized(monkeypatch):
    transport = _RelayTransport()
    monkeypatch.setattr(
        relay_module,
        "network",
        CommunityNetwork(transport_factory=lambda: httpx.MockTransport(transport)),
    )
    executor = RelayExecutor()
    executor._session_key = "fixture-session"

    with pytest.raises(ValueError) as error:
        await executor._post("/api/relay/poll", {"nodeId": "node-a"})

    assert "leak-fixture" not in str(error.value)


@pytest.mark.asyncio
async def test_relay_failure_result_is_sanitized(monkeypatch):
    submitted: list[tuple] = []

    async def fake_submit(command_id, ok, data, error):
        submitted.append((command_id, ok, data, error))

    async def broken(*_args, **_kwargs):
        raise ValueError('登录失败 token="leak-fixture"')

    executor = RelayExecutor()
    monkeypatch.setattr(executor, "_submit", fake_submit)
    monkeypatch.setattr(executor, "_execute", broken)

    await executor._run({"id": "cmd-1", "type": "sign.run", "payload": {}})

    assert submitted and submitted[0][1] is False
    assert "leak-fixture" not in submitted[0][3]
    assert "sign.run" in submitted[0][3]


@pytest.mark.parametrize(
    "text",
    [
        '{"JiaojiaojiaoToken":"secret-fixture"}',
        "devCode=secret-fixture",
        '{"vJson":"secret-fixture"}',
    ],
)
def test_sanitize_masks_jiaojiaojiao_fields(text):
    assert "secret-fixture" not in sanitize_log_message(text)


# sessionId 是 token_urlsafe(32) 量级，模型要求 32-128 位，占位串必须够长才不会被 422 拦下。
_SESSION = "x" * 32


@pytest.fixture()
def jjj_client() -> Iterator[TestClient]:
    with tempfile.TemporaryDirectory() as raw_dir:
        application = create_app(
            data_dir=Path(raw_dir), start_scheduler=False, mas_enabled=False
        )
        with TestClient(application, base_url="http://127.0.0.1") as test_client:
            test_client.headers.update(
                {"x-community-session": application.state.session_key}
            )
            yield test_client


@pytest.mark.parametrize(
    ("path", "body", "expected"),
    [
        ("/create", {"accountId": "x", "phone": "13800138000"}, "人机验证加载失败"),
        ("/send", {"sessionId": _SESSION, "verification": '{"a":1}'}, "短信发送未完成"),
        ("/login", {"sessionId": _SESSION, "smsCode": "123456"}, "皎皎角登录未完成"),
        ("/cancel", {"sessionId": _SESSION}, "关闭登录会话未完成"),
    ],
)
def test_jiaojiaojiao_endpoints_translate_unexpected_errors(
    jjj_client, monkeypatch, path, body, expected
):
    from app.core import jiaojiaojiao_login

    def explode(*_args, **_kwargs):
        raise RuntimeError("内部实现细节不应外泄")

    names = {
        "/create": "create_session",
        "/send": "send_sms",
        "/login": "finish_login",
        "/cancel": "cancel_session",
    }
    monkeypatch.setattr(jiaojiaojiao_login, names[path], explode)
    response = jjj_client.post("/api/login/jiaojiaojiao/sms" + path, json=body)

    assert response.status_code == 400
    message = _message(response)
    assert expected in message and "内部实现细节不应外泄" not in message
