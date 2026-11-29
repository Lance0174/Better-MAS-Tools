"""原生入口在网络与资料库暂不可用时仍可加载账号。"""

import json
import time
from concurrent.futures import ThreadPoolExecutor

import pytest

from app.core.android_embedded import EmbeddedAndroid
from app.core.state import state
from app.models.config import AccountData, SavedState
from app.models.gacha import GachaRecord
from app.services.network import network


@pytest.fixture
def native_engine(monkeypatch):
    for obj, attributes in (
        (state, ("data", "storage", "revision")),
        (network, ("transport_factory", "local_connections", "proxy")),
    ):
        for attribute in attributes:
            monkeypatch.setattr(obj, attribute, getattr(obj, attribute))

    class Native:
        def __init__(self):
            self.calls = []
            self.saved = None

        def call(self, operation, payload):
            self.calls.append(operation)
            if operation == "engine.stage":
                return "{}"
            if operation == "state.read":
                return json.dumps({"state": self.saved})
            if operation == "state.write":
                self.saved = json.loads(payload)["state"]
                return '{"saved":true}'
            raise AssertionError(f"unexpected Android operation: {operation}")

    native = Native()
    engine = EmbeddedAndroid(native)
    try:
        yield native, engine
    finally:
        engine.close()
        deadline = time.monotonic() + 3
        while engine.loop is not None and not engine.loop.is_closed():
            assert time.monotonic() < deadline
            time.sleep(0.01)


def request(engine, path, method="GET", body=None):
    result = json.loads(
        engine.request(json.dumps({"id": path, "path": path, "method": method, "body": json.dumps(body) if body else ""}))
    )
    return result["status"], json.loads(result["body"])


def test_embedded_android_starts_once_and_keeps_old_records(native_engine):
    native, engine = native_engine
    original = SavedState(accounts={"fixture": AccountData(Name="旧测试账号")}, results=[{"game": "测试游戏"}])
    original.gacha = [
        GachaRecord(game="arknights", playerUid="100001", id="fixture-1", poolType="limited",
                    name="合成抽卡记录", rarity=6, time="2026-11-27 12:00:00")
    ]
    original.settings.Theme = "dark"
    original.settings.OnboardingDismissed = True
    original.settings.CaptchaMode = "local_yunma"
    native.saved = original.model_dump_json()
    with ThreadPoolExecutor(max_workers=2) as executor:
        first, second = executor.map(lambda _: json.loads(engine.start())["data"], range(2))
    assert first == second
    assert first["Theme"] == "dark" and first["OnboardingDismissed"]
    assert first["CaptchaMode"] == "local_yunma"
    assert native.calls.count("state.read") == 1
    assert "wiki.read" not in native.calls and "http.request" not in native.calls
    assert request(engine, "/api/accounts")[1]["data"][0]["data"]["Name"] == "旧测试账号"
    assert request(engine, "/api/gacha?game=arknights")[1]["data"][0]["name"] == "合成抽卡记录"
    assert request(engine, "/api/mas/snapshot")[0] == 404

    status, created = request(engine, "/api/accounts", "POST", {"Name": " 合成角色名 ", "Enabled": False})
    assert status == 200
    uid = created["data"]["uid"]
    persisted = SavedState.model_validate_json(native.saved)
    assert persisted.accounts[uid].Name == "合成角色名" and not persisted.accounts[uid].Enabled
    assert persisted.accounts["fixture"] == original.accounts["fixture"]
    assert persisted.results == original.results
    assert persisted.gacha == original.gacha
    assert persisted.settings == original.settings


def test_embedded_android_failed_read_can_retry_without_writing(native_engine):
    native, engine = native_engine
    native.saved = "{broken"
    with pytest.raises(RuntimeError, match="手机配置读取失败"):
        engine.start()
    assert native.saved == "{broken"
    assert "state.write" not in native.calls
    native.saved = SavedState().model_dump_json()
    assert json.loads(engine.start())["code"] == 200
    assert native.calls.count("state.read") == 2


def test_embedded_android_passes_native_json_to_routes(native_engine):
    native, engine = native_engine
    settings = json.loads(engine.start())["data"]
    settings.update(Theme="dark", OnboardingDismissed=True)
    assert request(engine, "/api/settings", "PUT", settings)[0] == 200
    assert request(engine, "/api/activity", "POST", {"refresh": True}) == (
        200, {"code": 200, "status": "success", "message": "操作成功", "data": []}
    )
    saved = SavedState.model_validate_json(native.saved)
    assert saved.settings.Theme == "dark" and saved.settings.OnboardingDismissed
