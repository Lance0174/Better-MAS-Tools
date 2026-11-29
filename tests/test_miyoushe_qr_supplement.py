"""米游社扫码后补全 token 的回归：旧派生接口已判废，必须走通行证换票。

旧 getCookieAccountInfoBySToken 对只有 stoken_v2 的新版凭据返回 -464，
扫码链路此前仍调用它，导致界面提示登录成功但签到没有 cookie_token。
用例全部注入离线传输层或替换换票函数，不产生真实请求。
"""

import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent))

import miyoushe_fixtures as fixtures  # noqa: E402

from app.tools import miyoushe, miyoushe_qr  # noqa: E402

SCANNED_PARTS = {
    "stoken_v2": "v2_stoken",
    "stoken": "v2_stoken",
    "mid": "mid-value",
    "mid_v2": "mid-value",
    "stuid": "100",
    "ltuid": "100",
}

CONFIRMED_PAYLOAD = {
    "retcode": 0,
    "data": {
        "status": "Confirmed",
        "user_info": {"aid": "100", "mid": "mid-value"},
        "tokens": [{"token_type": "1", "token": "v2_stoken"}],
    },
}


@pytest.mark.asyncio
async def test_supplement_qr_tokens_uses_passport_exchange(monkeypatch):
    calls: list[int] = []

    async def fake_exchange(stoken, mid, token_type, device_id, proxy=None):
        calls.append(token_type)
        assert (stoken, mid) == ("v2_stoken", "mid-value")
        if token_type == miyoushe.TOKEN_TYPE_COOKIE_TOKEN:
            return "v2_cookie"
        return "v2_ltoken"

    monkeypatch.setattr(miyoushe, "_exchange_passport_token", fake_exchange)
    cookie_parts = dict(SCANNED_PARTS)

    assert await miyoushe_qr._supplement_qr_tokens(cookie_parts) is True

    assert calls == [
        miyoushe.TOKEN_TYPE_COOKIE_TOKEN,
        miyoushe.TOKEN_TYPE_LTOKEN,
    ]
    # 两代字段同进同退，-100 续签才有可替换的备选 token。
    assert cookie_parts["cookie_token"] == "v2_cookie"
    assert cookie_parts["cookie_token_v2"] == "v2_cookie"
    assert cookie_parts["ltoken"] == "v2_ltoken"
    assert cookie_parts["ltoken_v2"] == "v2_ltoken"


@pytest.mark.asyncio
async def test_supplement_qr_tokens_keeps_fields_when_exchange_fails(monkeypatch):
    async def fail(*args, **kwargs):
        raise ValueError(
            "派生 cookie_token 失败: 通行证换票 失败: 上游业务错误（错误码 -100）"
        )

    monkeypatch.setattr(miyoushe, "derive_miyoushe_tokens", fail)
    cookie_parts = dict(SCANNED_PARTS)

    assert await miyoushe_qr._supplement_qr_tokens(cookie_parts) is False

    # 扫描已拿到的 stoken_v2 / mid 不能被失败路径清空。
    assert cookie_parts == SCANNED_PARTS
    assert "cookie_token" not in cookie_parts


@pytest.mark.asyncio
async def test_passport_qr_reports_error_when_sign_credential_incomplete(monkeypatch):
    fixtures.install_transport(
        monkeypatch, fixtures.fixed_response(CONFIRMED_PAYLOAD)
    )

    async def fail(*args, **kwargs):
        raise ValueError("派生 cookie_token 失败: 通行证换票 失败: 上游业务错误")

    monkeypatch.setattr(miyoushe, "derive_miyoushe_tokens", fail)

    result = await miyoushe_qr._check_passport_app_qr_status(
        "ticket", "device-id"
    )

    assert result["status"] == "Error"
    assert result["message"] == miyoushe_qr.QR_SIGN_CREDENTIAL_INCOMPLETE_MESSAGE
    # 没有 cookie_token 时不能返回半套凭据，让 /save 误报登录成功。
    assert "cookies_str" not in result


@pytest.mark.asyncio
async def test_passport_qr_saves_cookie_token_after_exchange(monkeypatch):
    fixtures.install_transport(
        monkeypatch, fixtures.fixed_response(CONFIRMED_PAYLOAD)
    )

    async def fake_exchange(stoken, mid, token_type, device_id, proxy=None):
        return "v2_cookie" if token_type == miyoushe.TOKEN_TYPE_COOKIE_TOKEN else "v2_ltoken"

    monkeypatch.setattr(miyoushe, "_exchange_passport_token", fake_exchange)

    result = await miyoushe_qr._check_passport_app_qr_status(
        "ticket", "device-id"
    )

    assert result["status"] == "Confirmed"
    cookies_str = result["cookies_str"]
    assert "cookie_token=v2_cookie" in cookies_str
    assert "cookie_token_v2=v2_cookie" in cookies_str
    assert "ltoken=v2_ltoken" in cookies_str
