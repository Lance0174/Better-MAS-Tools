"""皎皎角短信、续期与签到契约，测试只使用内存传输和合成凭据。"""

import base64
import json
from urllib.parse import parse_qs

import httpx
import pytest
from Crypto.PublicKey import RSA
from fastapi.testclient import TestClient

from app.main import create_app
from app.services.network import network
from app.tools import jiaojiaojiao
from app.tools.jiaojiaojiao import JiaojiaojiaoClient, parse_credential


@pytest.fixture(scope="module")
def public_key():
    return base64.b64encode(
        RSA.generate(1024).public_key().export_key(format="DER")
    ).decode()


def _response(data=None, *, code=0, msg="", status=200):
    return httpx.Response(status, json={"code": code, "msg": msg, "data": data})


def test_sms_session_uses_one_device_and_survives_restart(
    tmp_path, monkeypatch, public_key
):
    prefix = "/api/login/jiaojiaojiao/sms"
    verification = '{"test":true,"value":"proof-fixture"}'
    device = ""
    sent = 0

    def upstream(request):
        nonlocal device, sent
        assert request.url.host == "dnabbs-api.yingxiong.com"
        assert request.method == "POST" and request.headers["source"] == "android"
        path = request.url.path
        body = parse_qs(request.content.decode())
        if path == "/config/switchAll":
            if not device:
                device = request.headers["devCode"]
            return _response({"captcha": "official-test-captcha"})
        assert request.headers["devCode"] == device
        if path == "/config/getRsaPublicKey":
            return _response({"key": public_key})
        if path == "/user/getSmsCode":
            assert len(request.headers["sa"]) == 43 and request.headers["tn"]
            assert body == {
                "mobile": ["13800138000"],
                "vJson": [verification],
                "isCaptcha": ["1"],
            }
            sent += 1
            return _response()
        if path == "/user/sdkLogin":
            assert body["code"] == ["123456"] and body["loginType"] == ["1"]
            return _response(
                json.dumps(
                    {
                        "token": "fixture-access-token",
                        "refreshToken": "fixture-refresh-token",
                    }
                )
            )
        assert (
            path == "/user/login/log"
            and request.headers["token"] == "fixture-access-token"
        )
        return _response()

    monkeypatch.setattr(
        network, "transport_factory", lambda: httpx.MockTransport(upstream)
    )
    application = create_app(
        data_dir=tmp_path, start_scheduler=False, mas_enabled=False
    )
    with TestClient(application, base_url="http://127.0.0.1") as client:
        client.headers["x-community-session"] = application.state.session_key
        uid = client.post("/api/accounts", json={"Name": "测试账号"}).json()["data"]["uid"]
        created = client.post(
            prefix + "/create", json={"accountId": uid, "phone": "13800138000"}
        ).json()
        session = {"sessionId": created["sessionId"]}
        assert created["captchaId"] == "official-test-captcha"
        assert (
            client.post(
                prefix + "/login", json={**session, "smsCode": "123456"}
            ).status_code
            == 400
        )
        assert (
            client.post(
                prefix + "/send", json={**session, "verification": verification}
            ).status_code
            == 200
        )
        assert (
            client.post(
                prefix + "/send", json={**session, "verification": verification}
            ).status_code
            == 400
        )
        response = client.post(prefix + "/login", json={**session, "smsCode": "123456"})
        assert response.status_code == 200
        assert "fixture-access-token" not in response.text
        assert (
            client.post(
                prefix + "/login", json={**session, "smsCode": "123456"}
            ).status_code
            == 400
        )
    assert sent == 1

    with TestClient(application, base_url="http://127.0.0.1") as client:
        client.headers["x-community-session"] = application.state.session_key
        accounts = client.get("/api/accounts")
        assert accounts.json()["data"][0]["jiaojiaojiaoConfigured"] is True
        assert (
            "fixture-access-token" not in accounts.text
            and "fixture-refresh-token" not in accounts.text
        )
        from app.core.state import state

        saved = parse_credential(state.require_account(uid).JiaojiaojiaoToken)
        assert saved.token == "fixture-access-token" and saved.device == device
        assert (
            client.post(
                "/api/accounts/update",
                json={"accountId": uid, "data": {"Name": "改名"}},
            ).status_code
            == 200
        )
        assert state.require_account(uid).JiaojiaojiaoToken == saved.serialize()


@pytest.mark.asyncio
async def test_sign_refreshes_once_and_does_not_treat_missing_award_as_signed(
    public_key,
):
    credential = parse_credential(
        '{"token":"old-fixture","devCode":"fixture-device","refreshToken":"refresh-fixture"}'
    )
    refreshed = []
    seen = []

    async def persist(value):
        refreshed.append(parse_credential(value))

    def upstream(request):
        path = request.url.path
        seen.append(path)
        if path == "/config/getRsaPublicKey":
            return _response({"key": public_key})
        if path == "/user/refreshToken":
            return _response(
                {"token": "new-fixture", "refreshToken": "rotated-fixture"}
            )
        if request.headers["token"] == "old-fixture":
            return _response(code=401, status=401)
        if path == "/encourage/signin/show":
            return _response(
                {
                    "todaySignin": False,
                    "signinTime": 0,
                    "period": {"id": 1},
                    "dayAward": [],
                }
            )
        assert path == "/user/signIn"
        return _response()

    async with httpx.AsyncClient(transport=httpx.MockTransport(upstream)) as client:
        results, current = await JiaojiaojiaoClient(client, credential.device).sign(
            credential, on_refresh=persist
        )

    assert [item["status"] for item in results] == ["失败", "成功"]
    assert "缺少今日奖励" in results[0]["reason"]
    assert "/encourage/signin/signin" not in seen
    assert seen.count("/user/refreshToken") == 1
    assert refreshed == [current] and current.refresh_token == "rotated-fixture"


@pytest.mark.asyncio
async def test_sign_never_replays_uncertain_request(public_key):
    credential = parse_credential(
        '{"token":"fixture-access","devCode":"fixture-device","refreshToken":"fixture-refresh"}'
    )
    paths = []

    def upstream(request):
        paths.append(request.url.path)
        if request.url.path == "/config/getRsaPublicKey":
            return _response({"key": public_key})
        if request.url.path == "/encourage/signin/show":
            return _response({"todaySignin": True})
        raise httpx.ReadTimeout("synthetic timeout", request=request)

    async def persist(_value):
        pytest.fail("超时不应轮换凭据")

    async with httpx.AsyncClient(transport=httpx.MockTransport(upstream)) as client:
        results, _ = await JiaojiaojiaoClient(client, credential.device).sign(
            credential, on_refresh=persist
        )

    assert [item["status"] for item in results] == ["已签到", "失败"]
    assert paths.count("/user/signIn") == 1 and "/user/refreshToken" not in paths


@pytest.mark.asyncio
async def test_captcha_id_falls_back_per_channel():
    """开关接口没给出可用 id 时，按 source 通道回退各自的常量，不能跨通道混用。"""

    async def upstream(request):
        assert request.url.path == "/config/switchAll"
        return _response({})

    async with httpx.AsyncClient(transport=httpx.MockTransport(upstream)) as client:
        android = await JiaojiaojiaoClient(client, "fixture-device").captcha_id()
        ios = await JiaojiaojiaoClient(
            client, "fixture-device", channel="ios"
        ).captcha_id()

    assert android == jiaojiaojiao.CAPTCHA_ID_ANDROID
    assert ios == jiaojiaojiao.CAPTCHA_ID_IOS
    assert android != ios
