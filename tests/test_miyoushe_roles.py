"""角色接口选择：有 cookie_token 走网页接口，App 会话只作兜底。"""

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


FULL_COOKIES = {
    "stuid": "100",
    "cookie_token": "v2_cookie",
    "cookie_token_v2": "v2_cookie",
    "ltoken": "v2_ltoken",
    "stoken_v2": "v2_stoken",
    "stoken": "v2_stoken",
    "mid": "mid-value",
}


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
async def test_role_query_falls_back_to_app_session_when_web_rejects():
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


@pytest.mark.asyncio
async def test_role_query_uses_app_session_without_cookie_token():
    client = _RecordingClient([_response(0)])
    cookies = {
        key: value for key, value in FULL_COOKIES.items() if "cookie_token" not in key
    }

    await miyoushe.fetch_miyoushe_role_response(
        client, cookies, device_id="device", timeout=10
    )

    assert [call["url"] for call in client.calls] == [miyoushe.APP_ROLES_URL]
