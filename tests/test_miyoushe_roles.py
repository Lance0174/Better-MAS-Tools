"""角色接口选路：网页优先，-100 先换票刷新，App 只作最后兜底。"""

import sys
from pathlib import Path

import httpx
import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent))

from app.tools import miyoushe  # noqa: E402


def _response(retcode: int) -> httpx.Response:
    return httpx.Response(
        200,
        json={"retcode": retcode, "data": {"list": []}},
        request=httpx.Request("GET", "https://example.invalid"),
    )


class _RecordingClient:
    def __init__(self, responses):
        self._responses = list(responses)
        self.calls = []

    async def get(self, url, *, headers=None, cookies=None, timeout=None):
        self.calls.append(
            {"url": url, "headers": dict(headers or {}), "cookies": dict(cookies or {})}
        )
        return self._responses.pop(0)


class _DummyClient:
    async def __aenter__(self):
        return self

    async def __aexit__(self, *_exc):
        return None


FULL_COOKIES = {
    "stuid": "100",
    "cookie_token": "v2_cookie",
    "cookie_token_v2": "v2_cookie",
    "ltoken": "v2_ltoken",
    "stoken_v2": "v2_stoken",
    "stoken": "v2_stoken",
    "mid": "mid-value",
}


async def _refresh_succeeds(stoken, mid, stuid, proxy=None):
    return {
        "cookie_token": "v2_new",
        "cookie_token_v2": "v2_new",
        "ltoken": "v2_new_ltoken",
        "ltoken_v2": "v2_new_ltoken",
    }


async def _refresh_fails(stoken, mid, stuid, proxy=None):
    raise ValueError("stoken 已失效")


@pytest.mark.asyncio
async def test_role_query_prefers_web_when_cookie_token_present():
    client = _RecordingClient([_response(0)])

    response = await miyoushe.fetch_miyoushe_role_response(
        client, dict(FULL_COOKIES), device_id="device", timeout=10
    )

    assert response.json()["retcode"] == 0
    assert [call["url"] for call in client.calls] == [miyoushe.ROLES_URL]
    assert client.calls[0]["headers"]["x-rpc-client_type"] == "5"


@pytest.mark.asyncio
async def test_role_query_refreshes_expired_cookie_token_then_retries_web(monkeypatch):
    monkeypatch.setattr(miyoushe, "derive_miyoushe_tokens", _refresh_succeeds)
    client = _RecordingClient([_response(-100), _response(0)])
    updates: list[str] = []

    async def on_update(serialized: str) -> None:
        updates.append(serialized)

    response = await miyoushe.fetch_miyoushe_role_response(
        client,
        dict(FULL_COOKIES),
        device_id="device",
        timeout=10,
        on_cookie_update=on_update,
    )

    assert response.json()["retcode"] == 0
    assert [call["url"] for call in client.calls] == [
        miyoushe.ROLES_URL,
        miyoushe.ROLES_URL,
    ]
    assert client.calls[1]["cookies"]["cookie_token"] == "v2_new"
    assert updates and "cookie_token=v2_new" in updates[0]


@pytest.mark.asyncio
async def test_role_query_refreshes_old_cookie_before_web(monkeypatch):
    monkeypatch.setattr(miyoushe, "derive_miyoushe_tokens", _refresh_succeeds)
    client = _RecordingClient([_response(0)])
    cookies = {
        key: value for key, value in FULL_COOKIES.items() if "cookie_token" not in key
    }

    await miyoushe.fetch_miyoushe_role_response(
        client, cookies, device_id="device", timeout=10
    )

    assert [call["url"] for call in client.calls] == [miyoushe.ROLES_URL]
    assert client.calls[0]["cookies"]["cookie_token"] == "v2_new"


@pytest.mark.asyncio
async def test_role_query_falls_back_to_app_when_refresh_fails(monkeypatch):
    monkeypatch.setattr(miyoushe, "derive_miyoushe_tokens", _refresh_fails)
    client = _RecordingClient([_response(-100), _response(0)])

    response = await miyoushe.fetch_miyoushe_role_response(
        client, dict(FULL_COOKIES), device_id="device", timeout=10
    )

    assert response.json()["retcode"] == 0
    assert [call["url"] for call in client.calls] == [
        miyoushe.ROLES_URL,
        miyoushe.APP_ROLES_URL,
    ]
    assert client.calls[1]["headers"]["x-rpc-client_type"] == "2"
    assert client.calls[1]["cookies"] == {
        "stuid": "100",
        "stoken": "v2_stoken",
        "mid": "mid-value",
    }
    assert response.extensions["miyoushe_web_retcode"] == -100


@pytest.mark.asyncio
async def test_role_query_uses_app_when_old_cookie_refresh_fails(monkeypatch):
    monkeypatch.setattr(miyoushe, "derive_miyoushe_tokens", _refresh_fails)
    client = _RecordingClient([_response(0)])
    cookies = {
        key: value for key, value in FULL_COOKIES.items() if "cookie_token" not in key
    }

    await miyoushe.fetch_miyoushe_role_response(
        client, cookies, device_id="device", timeout=10
    )

    assert [call["url"] for call in client.calls] == [miyoushe.APP_ROLES_URL]


@pytest.mark.asyncio
async def test_role_query_falls_back_to_app_on_non_json_web_response():
    client = _RecordingClient(
        [
            httpx.Response(
                200,
                text="<html>risk control</html>",
                request=httpx.Request("GET", "https://example.invalid"),
            ),
            _response(0),
        ]
    )

    response = await miyoushe.fetch_miyoushe_role_response(
        client, dict(FULL_COOKIES), device_id="device", timeout=10
    )

    assert response.json()["retcode"] == 0
    assert [call["url"] for call in client.calls] == [
        miyoushe.ROLES_URL,
        miyoushe.APP_ROLES_URL,
    ]
    assert "miyoushe_web_retcode" not in response.extensions


@pytest.mark.asyncio
async def test_get_game_roles_keeps_web_retcode_in_error(monkeypatch):
    app_response = httpx.Response(
        200,
        json={"retcode": -100, "data": None},
        extensions={"miyoushe_web_retcode": -5003},
        request=httpx.Request("GET", "https://example.invalid"),
    )

    async def fake_fetch(*_args, **_kwargs):
        return app_response

    monkeypatch.setattr(miyoushe, "fetch_miyoushe_role_response", fake_fetch)
    monkeypatch.setattr(miyoushe.network, "client", lambda **_kwargs: _DummyClient())

    with pytest.raises(ValueError) as error:
        await miyoushe._get_game_roles(
            "stuid=100; cookie_token=v2_cookie; stoken=v2_stoken; mid=mid-value"
        )

    message = str(error.value)
    assert "网页业务码 -5003" in message
    assert "App 业务码 -100" in message


@pytest.mark.asyncio
async def test_sign_in_reports_cookie_refreshed_by_role_lookup(monkeypatch):
    updates: list[str] = []

    async def fake_get_roles(
        cookie, *, proxy=None, device_id="", on_cookie_update=None
    ):
        assert on_cookie_update is not None
        await on_cookie_update(
            "stuid=100; cookie_token=v2_new; stoken=v2_stoken; mid=mid-value"
        )
        return []

    async def on_update(serialized: str) -> None:
        updates.append(serialized)

    monkeypatch.setattr(miyoushe, "_get_game_roles", fake_get_roles)

    results = await miyoushe.miyoushe_sign_in(
        "stuid=100; cookie_token=v2_old; stoken=v2_stoken; mid=mid-value",
        on_credential_update=on_update,
    )

    assert results == []
    assert updates and "cookie_token=v2_new" in updates[0]


