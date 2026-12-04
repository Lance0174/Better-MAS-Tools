"""账号凭据在线探测的默认行为、缓存与运行时避让。"""

import pytest

from app.core.runtime import runtime
from app.models.config import AccountData

import app.api.community as community_api


def _account() -> AccountData:
    return AccountData(
        Name="探测测试",
        MiyousheToken="cookie_token=abc; ltoken=def; ltuid=123",
    )


def _capture_public_probes(
    monkeypatch,
    *,
    sign_running: bool,
    activity_running: bool,
) -> list[bool]:
    seen: list[bool] = []

    async def fake_public(uid: str, data: AccountData, probe: bool = False):
        seen.append(probe)
        return community_api.AccountOut(
            uid=uid,
            data=data,
            jiaojiaojiaoConfigured=False,
            credentialStatus={},
        )

    monkeypatch.setattr(community_api.state.data, "accounts", {"uid-1": _account()})
    monkeypatch.setattr(community_api, "_public_account", fake_public)
    monkeypatch.setattr(runtime, "sign_running", sign_running)
    monkeypatch.setattr(runtime, "activity_running", activity_running)
    return seen


@pytest.mark.asyncio
async def test_public_account_does_not_probe_by_default(monkeypatch):
    calls: list[str] = []

    async def fail_if_called(field: str, value: str) -> str:
        calls.append(field)
        raise AssertionError("probe=False 不应发起在线探测")

    monkeypatch.setattr(community_api, "_online_state", fail_if_called)
    result = await community_api._public_account("uid-1", _account())

    assert calls == []
    assert result.credentialStatus["MiyousheToken"] == "unknown"


@pytest.mark.asyncio
async def test_public_account_probes_when_requested(monkeypatch):
    calls: list[str] = []

    async def online(field: str, value: str) -> str:
        calls.append(field)
        return "valid"

    monkeypatch.setattr(community_api, "_online_state", online)
    result = await community_api._public_account("uid-1", _account(), probe=True)

    assert calls == ["MiyousheToken"]
    assert result.credentialStatus["MiyousheToken"] == "valid"


@pytest.mark.asyncio
async def test_online_state_reuses_cache(monkeypatch):
    calls: list[str] = []

    async def probe(value: str, *, proxy=None, timeout: float = 5.0):
        calls.append(value)
        return "valid", ""

    monkeypatch.setattr(community_api, "_PROBE_CACHE", {})
    monkeypatch.setattr(community_api, "_PROBE_LOCKS", {})
    monkeypatch.setitem(community_api._PROBES, "MiyousheToken", probe)

    first = await community_api._online_state("MiyousheToken", "token-a")
    second = await community_api._online_state("MiyousheToken", "token-a")

    assert first == second == "valid"
    assert calls == ["token-a"]


@pytest.mark.asyncio
async def test_list_accounts_skips_probe_while_runtime_busy(monkeypatch):
    seen = _capture_public_probes(monkeypatch, sign_running=True, activity_running=False)

    await community_api.list_accounts(probe=True)

    assert seen == [False]


@pytest.mark.asyncio
async def test_list_accounts_defaults_to_no_probe(monkeypatch):
    seen = _capture_public_probes(monkeypatch, sign_running=False, activity_running=False)

    await community_api.list_accounts()

    assert seen == [False]


@pytest.mark.asyncio
async def test_list_accounts_skips_probe_while_activity_running(monkeypatch):
    seen = _capture_public_probes(monkeypatch, sign_running=False, activity_running=True)

    await community_api.list_accounts(probe=True)

    assert seen == [False]
