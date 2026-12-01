"""启动自救与登录提示的回归测试：损坏配置不能把程序锁死。"""

import asyncio

import pytest

from app.core import login
from app.core.state import CommunityState
from app.models.config import AccountData, SavedState
from app.services.storage import StateStorage


class _NoopStore:
    async def save_async(self, _candidate: SavedState) -> None:
        return None


def test_unreadable_state_is_quarantined_and_startup_continues(tmp_path):
    directory = tmp_path / "data"
    directory.mkdir()
    broken = directory / "state.json"
    broken.write_text('{"format": "dpapi-v1", "data": "not-a-valid-cipher"}', "utf-8")

    candidate = CommunityState()
    candidate.initialize(directory)  # 不能抛异常，否则桌面端只会停在启动失败对话框

    assert candidate.data == SavedState()
    assert not broken.exists()
    quarantined = list(directory.glob("state.json.unreadable-*"))
    assert len(quarantined) == 1
    assert "not-a-valid-cipher" in quarantined[0].read_text("utf-8")


@pytest.mark.asyncio
async def test_quarantined_state_can_be_written_again(tmp_path):
    directory = tmp_path / "data"
    directory.mkdir()
    (directory / "state.json").write_text("not json at all", "utf-8")

    candidate = CommunityState()
    candidate.initialize(directory)
    await candidate.create_account("主号")

    restored = CommunityState()
    restored.initialize(directory)
    assert [account.Name for account in restored.data.accounts.values()] == ["主号"]


def test_quarantine_keeps_file_when_already_gone(tmp_path):
    storage = StateStorage(tmp_path)
    assert storage.quarantine() is None


def test_check_qr_surfaces_tool_level_reason(monkeypatch):
    async def failing_status(*_args, **_kwargs):
        return {"status": "Error", "error": "扫码确认成功但响应未包含认证 Cookie"}

    from app.tools import miyoushe_qr

    monkeypatch.setattr(miyoushe_qr, "check_qr_status", failing_status)

    with pytest.raises(ValueError) as error:
        asyncio.run(login.check_qr("miyoushe", "ticket", "device"))
    assert "Cookie" in str(error.value)


def test_check_qr_prefers_message_over_error(monkeypatch):
    async def failing_status(*_args, **_kwargs):
        return {"status": "Error", "message": "扫描成功但缺少 mid", "error": "查询失败"}

    from app.tools import miyoushe_qr

    monkeypatch.setattr(miyoushe_qr, "check_qr_status", failing_status)

    with pytest.raises(ValueError) as error:
        asyncio.run(login.check_qr("miyoushe", "ticket", "device"))
    assert str(error.value) == "扫描成功但缺少 mid"


@pytest.mark.asyncio
async def test_account_edit_skips_untouched_credentials(monkeypatch):
    """编辑器回传整份草稿时，旧凭据不该拦住改名。"""

    from app.core import accounts as accounts_module

    candidate = CommunityState()
    candidate.storage = _NoopStore()
    candidate.data = SavedState()
    uid = "5c1f0f7e-9f4b-4f2f-8d8a-1d2c3b4a5e6f"
    candidate.data.accounts[uid] = AccountData(Name="旧名", KuroToken="legacy-token")

    monkeypatch.setattr(accounts_module, "state", candidate)
    monkeypatch.setattr(
        accounts_module, "validate_community_credential", _always_invalid
    )

    await accounts_module.update_account(
        uid, {"Name": "新名", "KuroToken": "legacy-token"}
    )

    assert candidate.data.accounts[uid].Name == "新名"


@pytest.mark.asyncio
async def test_account_edit_still_rejects_broken_new_credential(monkeypatch):
    from app.core import accounts as accounts_module

    candidate = CommunityState()
    candidate.storage = _NoopStore()
    candidate.data = SavedState()
    uid = "5c1f0f7e-9f4b-4f2f-8d8a-1d2c3b4a5e6f"
    candidate.data.accounts[uid] = AccountData(Name="旧名", KuroToken="legacy-token")

    monkeypatch.setattr(accounts_module, "state", candidate)
    monkeypatch.setattr(
        accounts_module, "validate_community_credential", _always_invalid
    )

    with pytest.raises(ValueError) as error:
        await accounts_module.update_account(
            uid, {"Name": "新名", "KuroToken": "changed-token"}
        )
    assert "库街区" in str(error.value)


class _Invalid:
    locally_valid = False


def _always_invalid(*_args, **_kwargs):
    return _Invalid()
