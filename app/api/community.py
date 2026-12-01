"""独立社区 HTTP 接口；业务流程交给 core，前端客户端从这些契约生成。"""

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
from app.utils.constants import UTC8

router = APIRouter(prefix="/api", tags=["Community"])


def _public_account(uid: str, data: AccountData) -> AccountOut:
    """对外只保留「是否绑定」，皎皎角凭据本身不回传。"""
    return AccountOut(
        uid=uid,
        data=data.model_copy(update={"JiaojiaojiaoToken": ""}),
        jiaojiaojiaoConfigured=bool(data.JiaojiaojiaoToken),
    )


@router.get("/accounts", response_model=AccountsOut, operation_id="listAccounts")
async def list_accounts() -> AccountsOut:
    return AccountsOut(
        data=[_public_account(uid, data) for uid, data in state.data.accounts.items()]
    )


@router.post("/accounts", response_model=AccountCreateOut, operation_id="createAccount")
async def create_account(body: AccountCreateIn) -> AccountCreateOut:
    runtime.require_idle()
    uid = await state.create_account(body.Name, enabled=body.Enabled)
    return AccountCreateOut(data=_public_account(uid, state.require_account(uid)))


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
