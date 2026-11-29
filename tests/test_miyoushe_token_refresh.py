"""米游社 -100 续签与云原神凭据兼容的离线回归。

覆盖替代 token 的使用顺序、换票额度、UID 别名冲突，以及云原神 Web 登录被判
认证失效后重换票。全部用 httpx.MockTransport 注入假传输层，不产生真实请求。
"""

import json
import sys
from pathlib import Path

import httpx
import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent))

import miyoushe_fixtures as fixtures  # noqa: E402

from app.services.network import network  # noqa: E402
from app.tools import cloud_genshin, miyoushe  # noqa: E402

_no_sleep = fixtures.no_sleep


@pytest.mark.asyncio
async def test_do_sign_recovers_from_100_with_v2_only_cookie(monkeypatch):
    seen: list[str] = []
    exchanges: list[int] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request.url.path)
        if request.url.path == "/account/ma-cn-session/app/exchange":
            body = json.loads(request.content.decode("utf-8"))
            exchanges.append(body["dst_token_type"])
            token = (
                "v2_refreshed"
                if body["dst_token_type"] == miyoushe.TOKEN_TYPE_COOKIE_TOKEN
                else "v2_ltoken"
            )
            return httpx.Response(
                200,
                json={"retcode": 0, "data": {"token": {"token": token}}},
                request=request,
            )
        if request.url.path == "/event/luna/sign":
            cookie = request.headers.get("Cookie", "")
            if "cookie_token=v2_refreshed" in cookie:
                return httpx.Response(
                    200,
                    json={"retcode": 0, "data": {"award": {"name": "原石", "cnt": 20}}},
                    request=request,
                )
            return httpx.Response(200, json={"retcode": -100}, request=request)
        return httpx.Response(200, json={"retcode": -1}, request=request)

    fixtures.install_transport(monkeypatch, handler)
    monkeypatch.setattr(miyoushe.asyncio, "sleep", _no_sleep)

    # 凭据只有 stoken_v2 / mid_v2：旧实现在 -100 分支会因「没有 stoken 键」直接失败。
    result, _ = await miyoushe._do_sign(
        "stuid_v2=100; stoken_v2=v2_stoken; mid_v2=mid-value; cookie_token=expired",
        miyoushe.GAME_CONFIG["hk4e_cn"],
        "cn_gf01",
        "100000001",
        "旅行者/旅行者(100000001)",
    )

    assert result["status"] == "成功"
    # cookie_token 只换一次，ltoken 是同一轮里顺带换的，不能重复换 cookie_token。
    assert exchanges.count(miyoushe.TOKEN_TYPE_COOKIE_TOKEN) == 1
    assert seen.count("/event/luna/sign") == 2


@pytest.mark.asyncio
async def test_do_sign_stops_when_only_v2_alias_equals_cookie_token(monkeypatch):
    """别名补齐后 cookie_token 与 cookie_token_v2 同值，替换不成新凭据就不该重发。"""

    seen: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request.url.path)
        return httpx.Response(200, json={"retcode": -100}, request=request)

    fixtures.install_transport(monkeypatch, handler)
    monkeypatch.setattr(miyoushe.asyncio, "sleep", _no_sleep)

    result, _ = await miyoushe._do_sign(
        "stuid_v2=100; cookie_token_v2=v2_expired",
        miyoushe.GAME_CONFIG["hk4e_cn"],
        "cn_gf01",
        "100000001",
        "旅行者/旅行者(100000001)",
    )

    assert result["status"] == "失败"
    assert "无可用替代 token" in result["reason"]
    # 无 stoken 可换票、两代 token 取值相同：只允许一轮原始请求。
    assert seen.count("/event/luna/sign") == 1


def test_apply_token_updates_never_keeps_stale_alias():
    """换票只回一代 token 时，对侧旧值不能留下，否则会被当成备选重发。"""

    cookies = {
        "cookie_token": "expired",
        "cookie_token_v2": "v2_expired",
        "ltoken": "old_ltoken",
        "ltoken_v2": "v2_old_ltoken",
        "stuid": "100",
    }

    miyoushe.apply_miyoushe_token_updates(
        cookies, {"cookie_token": "plain_cookie", "ltoken": "plain_ltoken"}
    )

    # 新值不带 v2_ 前缀：旧格式 token 不能顶替第二代字段，只能删掉过期值。
    assert cookies == {
        "cookie_token": "plain_cookie",
        "ltoken": "plain_ltoken",
        "stuid": "100",
    }


def test_apply_token_updates_mirrors_v2_generation():
    """换到的新值本身是 v2_ 格式时，两代字段写同一个值，取值相同不会重发。"""

    cookies = {
        "cookie_token": "expired",
        "cookie_token_v2": "v2_expired",
        "stuid": "100",
    }

    miyoushe.apply_miyoushe_token_updates(
        cookies, {"cookie_token": "v2_fresh", "cookie_token_v2": "v2_fresh"}
    )

    assert cookies == {
        "cookie_token": "v2_fresh",
        "cookie_token_v2": "v2_fresh",
        "stuid": "100",
    }


def test_uid_alias_keeps_original_when_exchange_returns_another_account():
    """换票返回别的 UID 时不能把 stuid 与 ltuid 混成两个账号。"""

    cookies = {"stuid": "100"}

    miyoushe._ensure_uid_aliases(cookies, "999")

    assert cookies == {"stuid": "100"}


@pytest.mark.asyncio
async def test_do_sign_exchanges_only_once_per_call(monkeypatch):
    """同一轮签到里换票成功却仍被拒时，不能每轮重试都再换一次票。"""

    seen: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request.url.path)
        if request.url.path == "/account/ma-cn-session/app/exchange":
            body = json.loads(request.content.decode("utf-8"))
            token = (
                "v2_refreshed"
                if body["dst_token_type"] == miyoushe.TOKEN_TYPE_COOKIE_TOKEN
                else "v2_ltoken"
            )
            return httpx.Response(
                200,
                json={"retcode": 0, "data": {"token": {"token": token}}},
                request=request,
            )
        return httpx.Response(200, json={"retcode": -100}, request=request)

    fixtures.install_transport(monkeypatch, handler)
    monkeypatch.setattr(miyoushe.asyncio, "sleep", _no_sleep)

    result, _cookie = await miyoushe._do_sign(
        "stuid=100; stoken=v2_stoken; mid=mid-value; cookie_token=expired",
        miyoushe.GAME_CONFIG["hk4e_cn"],
        "cn_gf01",
        "100000001",
        "旅行者/旅行者(100000001)",
    )

    assert result["status"] == "失败"
    assert "无可用替代 token" in result["reason"]
    # cookie_token 与 ltoken 各换一次就够，后续重试不得再消耗换票额度。
    assert seen.count("/account/ma-cn-session/app/exchange") == 2


@pytest.mark.asyncio
async def test_do_sign_substitutes_each_generation_once(monkeypatch):
    """v2 与 ltoken 各自只替代一次，但不能因为 v2 试过就跳过后面的 ltoken。"""

    seen: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request.url.path)
        return httpx.Response(200, json={"retcode": -100}, request=request)

    fixtures.install_transport(monkeypatch, handler)
    monkeypatch.setattr(miyoushe.asyncio, "sleep", _no_sleep)

    result, _ = await miyoushe._do_sign(
        "stuid=100; cookie_token=expired; "
        "cookie_token_v2=v2_expired; ltoken=lt_expired",
        miyoushe.GAME_CONFIG["hk4e_cn"],
        "cn_gf01",
        "100000001",
        "旅行者/旅行者(100000001)",
    )

    assert result["status"] == "失败"
    assert "无可用替代 token" in result["reason"]
    # 首次请求 + v2 替代重试 + ltoken 替代重试；每个代际各用一次就不再打。
    assert seen.count("/event/luna/sign") == 3


@pytest.mark.asyncio
async def test_do_sign_reaches_ltoken_after_v2_generation_fails(monkeypatch):
    """v2 那一代已经过期时，ltoken 仍要能被试到，否则可用凭据被白扔。"""

    seen: list[str] = []
    successful_cookie = "cookie_token=v2_ltoken_good"

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request.url.path)
        if request.url.path == "/event/luna/sign":
            cookie = request.headers.get("Cookie", "")
            if successful_cookie in cookie:
                return httpx.Response(
                    200,
                    json={"retcode": 0, "data": {"award": {"name": "原石", "cnt": 20}}},
                    request=request,
                )
            return httpx.Response(200, json={"retcode": -100}, request=request)
        return httpx.Response(200, json={"retcode": -1}, request=request)

    fixtures.install_transport(monkeypatch, handler)
    monkeypatch.setattr(miyoushe.asyncio, "sleep", _no_sleep)

    result, _ = await miyoushe._do_sign(
        "stuid=100; cookie_token=dead; cookie_token_v2=v2_dead; ltoken=v2_ltoken_good",
        miyoushe.GAME_CONFIG["hk4e_cn"],
        "cn_gf01",
        "100000001",
        "旅行者/旅行者(100000001)",
    )

    assert result["status"] == "成功"
    assert seen.count("/event/luna/sign") == 3


COMBO_TOKEN = "combo-fixture-token-value-0123456789"


def _cloud_genshin_handler(accepted_cookie: str | None, cookies: list[str]):
    """换票固定成功；webLogin 只在 Cookie 含 accepted_cookie 时放行。

    accepted_cookie 为 None 表示任何 Cookie 都放行，用于验证四代 token 同带。
    """

    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path == "/account/ma-cn-session/app/exchange":
            body = json.loads(request.content.decode("utf-8"))
            token = (
                "v2_cookie"
                if body["dst_token_type"] == miyoushe.TOKEN_TYPE_COOKIE_TOKEN
                else "v2_ltoken"
            )
            return httpx.Response(
                200, json={"retcode": 0, "data": {"token": {"token": token}}},
                request=request,
            )
        if request.url.path.endswith("/webLogin"):
            cookie = request.headers.get("Cookie", "")
            cookies.append(cookie)
            if accepted_cookie is not None and accepted_cookie not in cookie:
                return httpx.Response(200, json={"retcode": -100}, request=request)
            return httpx.Response(
                200,
                json={
                    "retcode": 0,
                    "message": "OK",
                    "data": {"combo_token": COMBO_TOKEN, "open_id": "open-1"},
                },
                request=request,
            )
        raise AssertionError(f"未预期的请求：{request.url}")

    return handler


@pytest.mark.asyncio
async def test_cloud_genshin_keeps_both_token_generations(monkeypatch):
    seen_cookies: list[str] = []
    fixtures.install_transport(
        monkeypatch, _cloud_genshin_handler(None, seen_cookies)
    )

    async with network.client() as client:
        credential, updated, _device = (
            await cloud_genshin._prepare_cloud_genshin_credential(
                client,
                "stuid=100; stoken=v2_stoken; mid=mid-value",
                proxy=None,
            )
        )

    assert updated is True
    assert "combo-fixture-token-value-0123456789" in credential
    cookie = seen_cookies[0]
    # 云原神对两代字段的兼容性不一致，必须四代同带。
    assert "cookie_token=v2_cookie" in cookie
    assert "cookie_token_v2=v2_cookie" in cookie
    assert "ltoken=v2_ltoken" in cookie
    assert "ltoken_v2=v2_ltoken" in cookie


@pytest.mark.asyncio
async def test_cloud_genshin_refreshes_when_existing_token_expired(monkeypatch):
    """凭据自带已过期的 cookie_token 时，webLogin 判失效后要换票重试一次。"""

    web_logins: list[str] = []
    fixtures.install_transport(
        monkeypatch, _cloud_genshin_handler("cookie_token=v2_cookie", web_logins)
    )

    async with network.client() as client:
        credential, updated, _device = (
            await cloud_genshin._prepare_cloud_genshin_credential(
                client,
                "stuid=100; stoken=v2_stoken; mid=mid-value; cookie_token=stale",
                proxy=None,
            )
        )

    assert updated is True
    assert COMBO_TOKEN in credential
    # 先拿旧 token 试一次，被判失效后才换票重登。
    assert len(web_logins) == 2
    assert "cookie_token=stale" in web_logins[0]
    assert "cookie_token=v2_cookie" in web_logins[1]


@pytest.mark.asyncio
async def test_cloud_genshin_refreshes_only_once_per_sign(monkeypatch):
    """刚换到的凭据仍被判失效时不再换票：重复换票只会拿到同一个值。"""

    exchanges: list[int] = []

    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path == "/account/ma-cn-session/app/exchange":
            body = json.loads(request.content.decode("utf-8"))
            exchanges.append(body["dst_token_type"])
            token = (
                "v2_cookie"
                if body["dst_token_type"] == miyoushe.TOKEN_TYPE_COOKIE_TOKEN
                else "v2_ltoken"
            )
            return httpx.Response(
                200,
                json={"retcode": 0, "data": {"token": {"token": token}}},
                request=request,
            )
        if request.url.path.endswith("/webLogin"):
            return httpx.Response(200, json={"retcode": -100}, request=request)
        raise AssertionError(f"未预期的请求：{request.url}")

    fixtures.install_transport(monkeypatch, handler)

    with pytest.raises(cloud_genshin.CloudGenshinAuthenticationError):
        async with network.client() as client:
            await cloud_genshin._prepare_cloud_genshin_credential(
                client,
                "stuid=100; stoken=v2_stoken; mid=mid-value",
                proxy=None,
            )

    # 一次换票链路会打两次 exchange（cookie_token + ltoken）；两次就成了四次。
    assert exchanges == [
        miyoushe.TOKEN_TYPE_COOKIE_TOKEN,
        miyoushe.TOKEN_TYPE_LTOKEN,
    ]
