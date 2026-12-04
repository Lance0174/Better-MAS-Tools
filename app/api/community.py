"""独立社区 HTTP 接口；业务流程交给 core，前端客户端从这些契约生成。"""

import asyncio
import hashlib
import time
from datetime import datetime
from typing import Literal

from fastapi import APIRouter, Request

from app.core import accounts, login
from app.core.runtime import runtime
from app.core.state import state
from app.models.config import AccountData, SettingsData
from app.models.schema import (
    AccountCreateIn,
    AccountCreateOut,
    AccountIdIn,
    AccountOut,
    AccountReorderIn,
    AccountRoleOut,
    AccountRolesIn,
    AccountRolesOut,
    AccountsOut,
    AccountUpdateIn,
    ActivityQueryIn,
    CommunityActivityOut,
    CommunityActivitySnapshotOut,
    OutBase,
    QrCheckIn,
    QrCheckOut,
    QrCreateOut,
    QrSaveIn,
    SettingsOut,
    SignAccountOut,
    StatusOut,
    TaygedoLoginIn,
)
from app.services.community_dns import CommunityConnectionError
from app.services.network import network
from app.tools.cloud_genshin import probe_cloud_genshin_credential
from app.tools.community_credentials import validate_community_credential
from app.tools.jiaojiaojiao import probe_jiaojiaojiao_credential
from app.tools.kuro import probe_kuro_credential
from app.tools.miyoushe import probe_miyoushe_credential
from app.tools.skland import probe_skland_credential
from app.tools.taygedo import probe_taygedo_credential
from app.utils.constants import UTC8

router = APIRouter(prefix="/api", tags=["Community"])

_CREDENTIAL_FIELDS = (
    "SklandToken",
    "MiyousheToken",
    "CloudGenshinToken",
    "KuroToken",
    "TaygedoToken",
    "JiaojiaojiaoToken",
)


_PROBE_TTL = 300.0
_PROBE_UNKNOWN_TTL = 60.0
_PROBE_TIMEOUT = 3.5
_PROBE_CONCURRENCY = 6
_PROBE_CACHE: dict[tuple[str, str], tuple[float, str]] = {}
_PROBE_LOCKS: dict[tuple[str, str], asyncio.Lock] = {}
_PROBE_SEMAPHORE = asyncio.Semaphore(_PROBE_CONCURRENCY)

_PROBES = {
    "SklandToken": probe_skland_credential,
    "MiyousheToken": probe_miyoushe_credential,
    "CloudGenshinToken": probe_cloud_genshin_credential,
    "KuroToken": probe_kuro_credential,
    "TaygedoToken": probe_taygedo_credential,
    "JiaojiaojiaoToken": probe_jiaojiaojiao_credential,
}


def _credential_states(data: AccountData) -> dict[str, str]:
    """先做本地格式校验，通过后再按需发起一次只读在线探测。"""
    states: dict[str, str] = {}
    for field in _CREDENTIAL_FIELDS:
        value = getattr(data, field, "")
        if not value:
            continue
        try:
            states[field] = validate_community_credential(field, value).state
        except Exception:
            states[field] = "invalid"
    return states


def _cached_online_state(field: str, value: str) -> str | None:
    """只读取缓存，不发网络请求；用于先返回本地状态、后台再补在线状态。"""
    digest = hashlib.sha256(value.encode("utf-8")).hexdigest()
    cached = _PROBE_CACHE.get((field, digest))
    if cached and cached[0] > time.monotonic():
        return cached[1]
    return None


async def _online_state(field: str, value: str) -> str:
    """在线探测单个社区凭据；按字段+Token 摘要缓存，避免并发重复请求。"""
    digest = hashlib.sha256(value.encode("utf-8")).hexdigest()
    key = (field, digest)
    cached = _PROBE_CACHE.get(key)
    if cached and cached[0] > time.monotonic():
        return cached[1]
    lock = _PROBE_LOCKS.setdefault(key, asyncio.Lock())
    async with lock:
        cached = _PROBE_CACHE.get(key)
        if cached and cached[0] > time.monotonic():
            return cached[1]
        probe_state = "unknown"
        probe = _PROBES.get(field)
        if probe is not None:
            try:
                async with _PROBE_SEMAPHORE:
                    probe_state, _ = await asyncio.wait_for(
                        probe(value, proxy=state.proxy, timeout=_PROBE_TIMEOUT),
                        timeout=_PROBE_TIMEOUT + 1,
                    )
            except Exception:
                probe_state = "unknown"
        ttl = _PROBE_TTL if probe_state in ("valid", "invalid") else _PROBE_UNKNOWN_TTL
        _PROBE_CACHE[key] = (time.monotonic() + ttl, probe_state)
        return probe_state


async def _public_account(uid: str, data: AccountData, probe: bool = False) -> AccountOut:
    """对外只保留「是否绑定」，皎皎角凭据本身不回传。

    probe=False 时只读在线状态缓存，不发起网络请求；未缓存过的凭据先返回
    unknown，由前端随后请求 probe=True 补状态，避免打开账号页被上游探测阻塞。
    """
    states = _credential_states(data)
    if getattr(data, "Enabled", True):
        probes = [
            (field, getattr(data, field, ""))
            for field, local_state in states.items()
            if local_state == "valid" and field in _PROBES
        ]
        if probes:
            if probe:
                online = await asyncio.gather(
                    *(_online_state(field, value) for field, value in probes)
                )
                for (field, _), online_state in zip(probes, online):
                    states[field] = online_state
            else:
                for field, value in probes:
                    states[field] = _cached_online_state(field, value) or "unknown"
    return AccountOut(
        uid=uid,
        data=data.model_copy(update={"JiaojiaojiaoToken": ""}),
        jiaojiaojiaoConfigured=bool(data.JiaojiaojiaoToken),
        credentialStatus=states,
    )


@router.get("/accounts", response_model=AccountsOut, operation_id="listAccounts")
async def list_accounts(probe: bool = False) -> AccountsOut:
    """账号列表默认只返回本地状态，在线探测必须显式 probe=1。

    签到或便笺执行期间禁止探测：同一账号的上游请求并发会触发风控，
    也可能和正在进行的换票/签到互相打断。
    """

    allow_probe = probe and not (runtime.sign_running or runtime.activity_running)
    data = await asyncio.gather(
        *(
            _public_account(uid, item, probe=allow_probe)
            for uid, item in state.data.accounts.items()
        )
    )
    return AccountsOut(data=list(data))


@router.post("/accounts", response_model=AccountCreateOut, operation_id="createAccount")
async def create_account(body: AccountCreateIn) -> AccountCreateOut:
    runtime.require_idle()
    uid = await state.create_account(body.Name, enabled=body.Enabled)
    return AccountCreateOut(
        data=await _public_account(uid, state.require_account(uid), probe=False)
    )


@router.post(
    "/accounts/roles", response_model=AccountRolesOut, operation_id="listAccountRoles"
)
async def list_account_roles(body: AccountRolesIn) -> AccountRolesOut:
    discovery = await accounts.discover_roles(body.accountId, body.platform)
    reason = discovery.activity_capability.reason
    return AccountRolesOut(
        status="partial" if reason else "success",
        data=[
            AccountRoleOut(
                game=role.game,
                roleUid=role.role_uid,
                roleName=role.role_name,
                server=role.server,
            )
            for role in discovery.roles
        ],
        warnings=[reason] if reason else [],
    )


@router.post("/accounts/update", response_model=OutBase, operation_id="updateAccount")
async def update_account(body: AccountUpdateIn) -> OutBase:
    runtime.require_idle()
    await accounts.update_account(
        body.accountId, body.data.model_dump(exclude_unset=True, exclude_none=True)
    )
    return OutBase()


@router.post("/accounts/delete", response_model=OutBase, operation_id="deleteAccount")
async def delete_account(body: AccountIdIn) -> OutBase:
    runtime.require_idle()
    await state.delete_account(body.accountId)
    return OutBase()


@router.post(
    "/accounts/reorder", response_model=OutBase, operation_id="reorderAccounts"
)
async def reorder_accounts(body: AccountReorderIn) -> OutBase:
    runtime.require_idle()
    await state.reorder_accounts(body.order)
    return OutBase()


@router.get("/settings", response_model=SettingsOut, operation_id="getSettings")
async def get_settings() -> SettingsOut:
    return SettingsOut(
        data=state.data.settings.model_copy(update={"YunmaToken": None}),
        yunmaConfigured=bool(state.data.settings.YunmaToken),
        localConnections=network.local_connections,
    )


@router.put("/settings", response_model=OutBase, operation_id="updateSettings")
async def update_settings(body: SettingsData, request: Request) -> OutBase:
    runtime.require_idle()
    from urllib.parse import urlsplit

    if body.Proxy and not network.local_connections:
        raise ValueError("纯 Cloudflare 版不支持本机代理")

    if body.Proxy and urlsplit(body.Proxy).scheme not in {
        "http",
        "https",
        "socks5",
        "socks5h",
    }:
        raise ValueError("代理地址必须包含有效的协议")
    if body.YunmaToken is None:
        body.YunmaToken = state.data.settings.YunmaToken
    if request.app.state.mas_enabled:
        from app.services.mas import validate_base_url

        body.MasBaseUrl = validate_base_url(body.MasBaseUrl)
    elif (
        body.MasBaseUrl != state.data.settings.MasBaseUrl
        or body.RelayEnabled
        or body.CloudMode
    ):
        raise ValueError("手机版不支持 MAS 管理或远端控制配置")
    await state.update_settings(body)
    return OutBase()


@router.get("/status", response_model=StatusOut, operation_id="getStatus")
async def get_status() -> StatusOut:
    grouped = state.sign_results()
    return StatusOut(
        running=runtime.sign_running,
        activityRunning=runtime.activity_running,
        revision=state.revision,
        today=datetime.now(tz=UTC8).strftime("%Y-%m-%d"),
        results={
            key: [SignAccountOut.model_validate(item) for item in value]
            for key, value in grouped.items()
        },
    )


@router.post("/sign", response_model=OutBase, operation_id="manualSign")
async def manual_sign() -> OutBase:
    await runtime.sign(force=True)
    # 账号存在但都没有可用凭据时不会产生今天的结果，不能回“签到执行完成”让用户以为签过了。
    today = datetime.now(tz=UTC8).strftime("%Y-%m-%d")
    signed_today = any(
        str(game.get("signedAt") or "").startswith(today)
        for accounts in state.sign_results().values()
        for account in accounts
        for game in account.get("games") or []
    )
    if not signed_today:
        return OutBase(message="没有可签到的平台，请先在账号管理里登录各平台账号")
    return OutBase(message="签到执行完成，请查看各游戏结果")


@router.post(
    "/activity", response_model=CommunityActivityOut, operation_id="queryActivity"
)
async def query_activity(body: ActivityQueryIn) -> CommunityActivityOut:
    snapshots = await runtime.activity(body.accountIds, refresh=body.refresh)
    return CommunityActivityOut(
        data=[
            CommunityActivitySnapshotOut(
                account=item.account,
                accountUid=item.account_uid,
                game=item.game,
                platform=item.platform,
                status=item.status,
                completed=item.completed,
                target=item.target,
                tasks=[dict(task) for task in item.tasks],
                resources=[dict(resource) for resource in item.resources],
                reason=item.reason,
                updatedAt=item.updated_at,
                roleName=item.role_name,
                roleUid=item.role_uid,
                server=item.server,
                source=item.source,
            )
            for item in snapshots
        ]
    )


@router.post(
    "/login/{provider}/qr/create", response_model=QrCreateOut, operation_id="createQr"
)
async def create_qr(provider: Literal["miyoushe", "skland"]) -> QrCreateOut:
    try:
        result = await login.create_qr(provider)
        return QrCreateOut(
            ticket=str(result["ticket"]),
            device=str(result["device"]),
            qr_url=str(result["qr_url"]),
        )
    except CommunityConnectionError as error:
        raise ValueError(str(error)) from None
    except ValueError:
        # 工具层抛的中文原因（上游拒绝、二维码解析失败）比通用文案有用得多，
        # 原样上抛；main 的 ValueError 处理器会把它写进 message。
        raise
    except Exception:
        # 其余未知异常禁止回显请求和原始响应，避免凭据进入日志或错误页面。
        raise ValueError("二维码创建失败，请稍后重试") from None


@router.post(
    "/login/{provider}/qr/check", response_model=QrCheckOut, operation_id="checkQr"
)
async def check_qr(
    provider: Literal["miyoushe", "skland"], body: QrCheckIn
) -> QrCheckOut:
    try:
        result = await login.check_qr(provider, body.ticket, body.device)
        return QrCheckOut(
            status=str(result.get("status") or "error"),
            cookies_str=str(result.get("cookies_str") or ""),
            scan_code=str(result.get("scan_code") or ""),
            message=str(result.get("message") or ""),
        )
    except CommunityConnectionError as error:
        raise ValueError(str(error)) from None
    except ValueError:
        # 轮询失败要能看出是网络还是凭据问题，别一律报「请稍后重试」。
        raise
    except Exception:
        raise ValueError("二维码状态查询失败，请稍后重试") from None


@router.post("/login/{provider}/qr/save", response_model=OutBase, operation_id="saveQr")
async def save_qr(provider: Literal["miyoushe", "skland"], body: QrSaveIn) -> OutBase:
    runtime.require_idle()
    try:
        await login.save_qr(
            provider, body.account_uid, cookie=body.cookie, scan_code=body.scan_code
        )
    except CommunityConnectionError as error:
        # 连不上社区域名（DNS 污染、TUN/Fake-IP、代理握手失败）时，transport 已经
        # 写好了能照着做的中文原因，别再把它盖成「请检查账号及登录状态」。
        detail = str(error).strip()
        raise ValueError(detail or "登录凭据保存失败，请检查网络后重试") from None
    except ValueError:
        # 「获得森空岛 cred 失败: …」「接口响应解码失败，请检查系统代理/TUN…」这类
        # 已经带着线索的原因直接送到界面，用户才知道该改代理还是重扫码。
        raise
    except Exception:
        raise ValueError("登录凭据保存失败，请检查账号及登录状态") from None
    return OutBase(message="登录凭据已保存")


@router.post("/login/taygedo", response_model=OutBase, operation_id="loginTaygedo")
async def login_taygedo(body: TaygedoLoginIn) -> OutBase:
    runtime.require_idle()
    try:
        await login.login_taygedo(
            body.accountId, body.phone, body.password.get_secret_value()
        )
    except ValueError:
        raise
    except Exception:
        raise ValueError("塔吉多登录失败，请检查账号密码或稍后重试") from None
    return OutBase(message="塔吉多凭据已保存")
