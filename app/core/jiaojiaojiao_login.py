"""皎皎角短信会话只在进程内使用，正式凭据通过账号存储写入。"""

import asyncio
import hashlib
import json
import re
import secrets
from dataclasses import dataclass, field

from app.core.accounts import update_account
from app.core.runtime import runtime
from app.core.state import state
from app.services.network import network
from app.tools.jiaojiaojiao import (
    TOKEN_FIELD,
    JiaojiaojiaoClient,
    JiaojiaojiaoUnavailableError,
)

_SESSION_LIFETIME = 300
_SMS_INTERVAL = 60


@dataclass
class SmsSession:
    account_id: str
    phone: str = field(repr=False)
    device: str = field(default_factory=lambda: "2" + secrets.token_hex(16), repr=False)
    expiry: asyncio.TimerHandle | None = field(default=None, repr=False)
    sent: bool = False
    busy: bool = False
    attempts: int = 0
    credential: str = field(default="", repr=False)


_sessions: dict[str, SmsSession] = {}
_cooldowns: dict[bytes, float] = {}


def cancel_session(session_id: str) -> None:
    session = _sessions.pop(session_id, None)
    if session and session.expiry:
        session.expiry.cancel()


def clear_sessions() -> None:
    for session_id in list(_sessions):
        cancel_session(session_id)
    _cooldowns.clear()


def _require_session(session_id: str) -> SmsSession:
    session = _sessions.get(session_id)
    if session is None:
        raise ValueError("登录会话已过期，请重新获取验证码")
    if session.busy:
        raise ValueError("登录请求正在执行，请稍候")
    return session


async def create_session(account_id: str, phone: str) -> tuple[str, str]:
    account_key = state.match_account_uid(account_id)
    if account_key is None:
        raise ValueError("账号组不存在")
    if re.fullmatch(r"1[3-9][0-9]{9}", phone) is None:
        raise ValueError("请输入有效的中国大陆手机号")
    if len(_sessions) >= 16:
        raise ValueError("登录会话过多，请关闭其他登录窗口或稍后重试")
    session_id = secrets.token_urlsafe(32)
    session = SmsSession(account_key, phone)
    # 先取人机验证 id 再登记会话：取不回来就直接失败，不留下能被 /send
    # 命中、随后又被注销的半成品会话。
    async with network.client(
        proxy=state.proxy, timeout=10, log_business_message=False
    ) as client:
        captcha_id = await JiaojiaojiaoClient(client, session.device).captcha_id()
    loop = asyncio.get_running_loop()
    session.expiry = loop.call_later(_SESSION_LIFETIME, cancel_session, session_id)
    _sessions[session_id] = session
    return session_id, captcha_id


async def send_sms(session_id: str, verification: str) -> None:
    session = _require_session(session_id)
    state.require_account(session.account_id)
    try:
        solution = json.loads(verification)
    except (ValueError, RecursionError):
        solution = None
    if not isinstance(solution, dict) or not solution:
        raise ValueError("请先完成皎皎角人机验证")
    if session.sent:
        raise ValueError("本次短信已发送，请填写收到的验证码")
    loop = asyncio.get_running_loop()
    phone_key = hashlib.sha256(session.phone.encode()).digest()
    if _cooldowns.get(phone_key, 0.0) > loop.time():
        raise ValueError("请等待 60 秒后再获取短信验证码")
    deadline = loop.time() + _SMS_INTERVAL
    _cooldowns[phone_key] = deadline

    def clear_cooldown() -> None:
        # 只清理本次写入的那一条，避免把随后新发起的冷却窗口一并删掉。
        if _cooldowns.get(phone_key) == deadline:
            _cooldowns.pop(phone_key, None)

    loop.call_later(_SMS_INTERVAL, clear_cooldown)
    session.busy = True
    try:
        async with network.client(
            proxy=state.proxy, timeout=10, log_business_message=False
        ) as client:
            await JiaojiaojiaoClient(client, session.device).send_sms(
                session.phone, verification
            )
        session.sent = True
    except BaseException:
        # 短信没有发出去就不该占用 60 秒冷却，否则用户只能干等。
        clear_cooldown()
        raise
    finally:
        session.busy = False


async def finish_login(session_id: str, code: str) -> None:
    runtime.require_idle()
    session = _require_session(session_id)
    state.require_account(session.account_id)
    if not session.sent:
        raise ValueError("请先获取短信验证码")
    if not re.fullmatch(r"[0-9]{4,8}", code):
        raise ValueError("请输入正确的短信验证码")
    session.busy = True
    try:
        if not session.credential:
            try:
                async with network.client(
                    proxy=state.proxy, timeout=10, log_business_message=False
                ) as client:
                    credential = await JiaojiaojiaoClient(client, session.device).login(
                        session.phone, code
                    )
            except JiaojiaojiaoUnavailableError:
                raise
            except ValueError:
                session.attempts += 1
                if session.attempts >= 5:
                    cancel_session(session_id)
                    raise ValueError("验证次数过多，请重新获取短信验证码") from None
                raise
            session.credential = credential.serialize()
        if _sessions.get(session_id) is not session:
            raise ValueError("登录会话已关闭，请重新获取验证码")
        runtime.require_idle()
        try:
            # 统一走账号编排：与手动绑定共用同一套凭据校验（含登录票据剥离）。
            await update_account(
                session.account_id, {TOKEN_FIELD: session.credential}
            )
        except ValueError:
            raise
        except OSError:
            raise ValueError("皎皎角凭据保存失败，请重试，原凭据已保留") from None
        except Exception:
            raise ValueError("皎皎角凭据保存失败，请重试，原凭据已保留") from None
        cancel_session(session_id)
    finally:
        session.busy = False
