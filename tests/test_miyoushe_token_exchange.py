"""米游社通行证换票的协议回归：请求结构、DS、错误收口与回退顺序。

上游 api-takumi 域的 getCookieAccountInfoBySToken 已被判废，只留作兜底；
签到前与 -100 续签都改走通行证换票。全部用 httpx.MockTransport 注入假传输层，
不产生真实请求。
"""

import hashlib
import json
import sys
from pathlib import Path

import httpx
import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent))

import miyoushe_fixtures as fixtures  # noqa: E402

from app.tools import miyoushe  # noqa: E402

UPSTREAM_MARKER = fixtures.UPSTREAM_MARKER


@pytest.mark.asyncio
async def test_passport_exchange_sends_v2_body_and_signed_ds(monkeypatch):
    calls: list[httpx.Request] = []
    fixtures.install_transport(
        monkeypatch,
        fixtures.fixed_response(
            {"retcode": 0, "data": {"token": {"token": "v2_cookie_token"}}}, calls
        ),
    )

    token = await miyoushe._exchange_passport_token(
        "v2_stoken",
        "mid-value",
        miyoushe.TOKEN_TYPE_COOKIE_TOKEN,
        "device-id",
    )

    assert token == "v2_cookie_token"
    assert len(calls) == 1
    request = calls[0]
    assert str(request.url) == miyoushe.PASSPORT_EXCHANGE_URL
    body_text = request.content.decode("utf-8")
    assert json.loads(body_text) == {
        "dst_token_type": 4,
        "src_token": {"token": "v2_stoken", "token_type": 1},
        "mid": "mid-value",
    }
    assert request.headers["x-rpc-app_id"] == "bll8iq97cem8"
    timestamp, nonce, digest = request.headers["DS"].split(",")
    # b 必须是实际发送的 JSON 字节，服务端会原样重算。
    expected = hashlib.md5(
        f"salt={miyoushe.SALT_PASSPORT_EXCHANGE}&t={timestamp}"
        f"&r={nonce}&b={body_text}&q=".encode()
    ).hexdigest()
    assert digest == expected


@pytest.mark.asyncio
async def test_passport_exchange_does_not_echo_upstream_message(monkeypatch):
    fixtures.install_transport(
        monkeypatch,
        fixtures.fixed_response({"retcode": -1, "message": UPSTREAM_MARKER}),
    )

    with pytest.raises(ValueError) as error:
        await miyoushe._exchange_passport_token(
            "v2_stoken", "mid-value", miyoushe.TOKEN_TYPE_COOKIE_TOKEN, "device-id"
        )

    message = str(error.value)
    assert UPSTREAM_MARKER not in message
    assert "-1" in message
    assert "上游业务错误" in message


@pytest.mark.asyncio
async def test_passport_exchange_treats_float_zero_as_success(monkeypatch):
    """上游若把 retcode 写成 0.0，仍需按成功处理，不能丢错误码走失败分支。"""

    fixtures.install_transport(
        monkeypatch,
        fixtures.fixed_response(
            {"retcode": 0.0, "data": {"token": {"token": "v2_cookie_token"}}}
        ),
    )

    token = await miyoushe._exchange_passport_token(
        "v2_stoken", "mid-value", miyoushe.TOKEN_TYPE_COOKIE_TOKEN, "device-id"
    )

    assert token == "v2_cookie_token"


@pytest.mark.asyncio
async def test_passport_exchange_rejects_token_with_cookie_separator(monkeypatch):
    """token 里带分号时回写会污染 Cookie，必须按换票失败处理。"""

    fixtures.install_transport(
        monkeypatch,
        fixtures.fixed_response(
            {"retcode": 0, "data": {"token": {"token": "v2_x; stuid=999"}}}
        ),
    )

    with pytest.raises(ValueError) as error:
        await miyoushe._exchange_passport_token(
            "v2_stoken", "mid-value", miyoushe.TOKEN_TYPE_COOKIE_TOKEN, "device-id"
        )

    assert "返回数据格式无效" in str(error.value)
    assert "stuid=999" not in str(error.value)


@pytest.mark.asyncio
async def test_passport_exchange_tolerates_null_data(monkeypatch):
    fixtures.install_transport(
        monkeypatch, fixtures.fixed_response({"retcode": 0, "data": None})
    )

    with pytest.raises(ValueError) as error:
        await miyoushe._exchange_passport_token(
            "v2_stoken", "mid-value", miyoushe.TOKEN_TYPE_COOKIE_TOKEN, "device-id"
        )

    assert "返回数据格式无效" in str(error.value)


@pytest.mark.parametrize(
    ("value", "expected"),
    [
        (-100, "-100"),
        ("+7", "+7"),
        ("00123", "00123"),
        ("FABRICATED_CODE", ""),
        ("1" * 11, ""),
        ("１２３", ""),
        (3.14, ""),
        (True, ""),
        (None, ""),
    ],
)
def test_error_code_normalization_accepts_only_numbers(value, expected):
    assert miyoushe._normalize_error_code(value) == expected


def test_exchange_error_keeps_status_but_not_body():
    request = httpx.Request("POST", miyoushe.PASSPORT_EXCHANGE_URL)
    response = httpx.Response(503, text=UPSTREAM_MARKER, request=request)
    error = miyoushe._as_token_exchange_error(
        "通行证换票", httpx.HTTPStatusError("boom", request=request, response=response)
    )

    message = str(error)
    assert "HTTP 503" in message
    assert UPSTREAM_MARKER not in message


def test_exchange_error_keeps_inner_stage():
    """内层已经带阶段（如 ltoken 换票）时，重包必须保留它而不是退回外层名字。"""

    inner = miyoushe._TokenExchangeError("ltoken 换票", "上游业务错误", "-100")
    wrapped = miyoushe._as_token_exchange_error("通行证换票", inner)

    # 两段都留下：外层说明是哪个调用点，内层说明真正失败的那一步。
    assert "通行证换票" in str(wrapped)
    assert "ltoken 换票" in str(wrapped)
    assert "-100" in str(wrapped)


@pytest.mark.asyncio
async def test_unexpected_exchange_bug_is_not_swallowed_as_business_error(monkeypatch):
    """换票链路的 except 只收网络/解析/业务码，编程错误必须冒出去。

    收成「上游业务错误」会把 AttributeError 这类真 bug 伪装成上游问题，
    排障时只能看到一条正常失败，找不到代码位置。
    """

    async def broken(*_args, **_kwargs):
        raise AttributeError("unexpected attribute on response")

    monkeypatch.setattr(miyoushe, "_safe_json_parse", broken)

    with pytest.raises(AttributeError):
        await miyoushe._exchange_passport_token(
            "v2_stoken",
            "mid-value",
            miyoushe.TOKEN_TYPE_COOKIE_TOKEN,
            "device-id",
        )


@pytest.mark.asyncio
async def test_exchange_falls_back_to_passport_then_takumi(monkeypatch):
    paths: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        paths.append(request.url.path)
        # 按 host 判 takumi：两个派生接口的 path 后缀完全相同，只比 path 的守卫
        # 永远不成立，兜底被调用也不会报错，等于没测。
        if request.url.host == "api-takumi.mihoyo.com":
            raise AssertionError("takumi 兜底不应在 passport 成功时被调用")
        if request.url.path.endswith("/getCookieAccountInfoBySToken"):
            assert request.url.host == "passport-api.mihoyo.com"
            return httpx.Response(
                200,
                json={"retcode": 0, "data": {"cookie_token": "v2_from_passport"}},
                request=request,
            )
        return httpx.Response(200, json={"retcode": -1}, request=request)

    fixtures.install_transport(monkeypatch, handler)

    tokens = await miyoushe.derive_miyoushe_tokens("v2_stoken", "mid-value", "100")

    assert tokens["cookie_token"] == "v2_from_passport"
    assert tokens["cookie_token_v2"] == "v2_from_passport"
    assert paths[0] == "/account/ma-cn-session/app/exchange"


@pytest.mark.asyncio
async def test_direct_exchange_writes_both_generations_and_ltoken(monkeypatch):
    def handler(request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content.decode("utf-8"))
        if body["dst_token_type"] == miyoushe.TOKEN_TYPE_COOKIE_TOKEN:
            return httpx.Response(
                200,
                json={"retcode": 0, "data": {"token": {"token": "v2_cookie"}}},
                request=request,
            )
        return httpx.Response(
            200,
            json={"retcode": 0, "data": {"token": {"token": "v2_ltoken"}}},
            request=request,
        )

    fixtures.install_transport(monkeypatch, handler)

    tokens = await miyoushe.derive_miyoushe_tokens("v2_stoken", "mid-value", "100")

    assert tokens == {
        "cookie_token": "v2_cookie",
        "cookie_token_v2": "v2_cookie",
        "ltoken": "v2_ltoken",
        "ltoken_v2": "v2_ltoken",
    }


@pytest.mark.asyncio
async def test_derive_rejects_cookie_token_from_another_uid(monkeypatch):
    """派生接口返回的 uid 与 Cookie 不一致时必须整次失败，不能写回混号凭据。"""

    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path.endswith("/app/exchange"):
            return httpx.Response(200, json={"retcode": -1}, request=request)
        return httpx.Response(
            200,
            json={
                "retcode": 0,
                "data": {"cookie_token": "v2_other_account", "uid": "200"},
            },
            request=request,
        )

    fixtures.install_transport(monkeypatch, handler)

    with pytest.raises(ValueError) as error:
        await miyoushe.derive_miyoushe_tokens("v2_stoken", "mid-value", "100")

    assert "UID 与 Cookie 不一致" in str(error.value)
    assert "v2_other_account" not in str(error.value)

