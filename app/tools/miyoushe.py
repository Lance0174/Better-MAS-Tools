#   AUTO-MAS: A Multi-Script, Multi-Config Management and Automation Software
#   Copyright © 2024-2025 DLmaster361
#   Copyright © 2025-2026 AUTO-MAS Team

#   This file incorporates work covered by the following copyright and
#   permission notice:
#
#       nonebot-plugin-mystool Copyright © 2023-2025 Ljzd-PRO
#       https://github.com/Ljzd-PRO/nonebot-plugin-mystool
#
#       MYS_Game_Singin Copyright © 2023 GildedFlames
#       https://github.com/GildedFlames/MYS_Game_Singin
#
#       MihoyoBBSTools Copyright (c) 2021-2022 Womsxd (MIT License)
#       https://github.com/Womsxd/MihoyoBBSTools
#
#       A-game_checkin Copyright (c) 2025 yoshino-xiao7 (MIT License)
#       https://github.com/yoshino-xiao7/A-game_checkin

#   This file is part of AUTO-MAS.

#   AUTO-MAS is free software: you can redistribute it and/or modify
#   it under the terms of the GNU Affero General Public License as
#   published by the Free Software Foundation, either version 3 of
#   the License, or (at your option) any later version.

#   AUTO-MAS is distributed in the hope that it will be useful,
#   but WITHOUT ANY WARRANTY; without even the implied warranty of
#   MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
#   GNU Affero General Public License for more details.

#   You should have received a copy of the GNU Affero General Public License
#   along with AUTO-MAS. If not, see <https://www.gnu.org/licenses/>.

#   Contact: DLmaster_361@163.com


import asyncio
import hashlib
import json
import math
import random
import re
import string
import time
import uuid
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from typing import Dict

import httpx

from app.services.network import network
from app.tools.community_contract import COMMUNITY_SIGN_SUCCESS_STATUSES
from app.utils.logger import get_logger
from app.utils.security import format_exception_reason

logger = get_logger("米游社签到任务")


# ==================== 常量 ====================

# 签到 API（对齐参考项目域名）
ROLES_URL = "https://api-takumi.mihoyo.com/binding/api/getUserGameRolesByCookie"
# App 扫码只需 stoken、mid 和 stuid；请求契约参考 Starward PassportClient。
APP_ROLES_URL = "https://api-takumi.miyoushe.com/binding/api/getUserGameRolesByStoken"
# 移动端 DS 盐值必须与 MIYOUSHE_VERSION 同源升级：2.117.0 对应下面这组。
# 旧盐 24cf11fb14a84f0683e7cadf7c788ba2 会让该接口固定返回 -10001 invalid request。
_APP_ROLES_DS_SALT = "9c7b896d7483e9070b27c55f1959c4d5"
SIGN_URL = "https://api-takumi.mihoyo.com/event/luna/sign"
ZZZ_SIGN_URL = "https://act-nap-api.mihoyo.com/event/luna/zzz/sign"
ZZZ_INFO_URL = "https://act-nap-api.mihoyo.com/event/luna/zzz/info"
ZZZ_HOME_URL = "https://act-nap-api.mihoyo.com/event/luna/zzz/home"
HOME_URL = "https://api-takumi.mihoyo.com/event/luna/home"
INFO_URL = "https://api-takumi.mihoyo.com/event/luna/info"

# Passport Token 派生 API（对齐 MihoyoBBSTools 域名）
PASSPORT_COOKIE_URL = (
    "https://api-takumi.mihoyo.com/auth/api/getCookieAccountInfoBySToken"
)
# api-takumi 域的派生接口已被上游判废，只留作最后兜底；现在优先走通行证换票，
# 把 stoken_v2 + mid 换成 cookie_token_v2 / ltoken_v2。
# 端点、盐值与请求头对照 AUTO-MAS 上游 PR #2247
# （fix(community): 米游社 stoken_v2 换票签到并兼容云原神凭据）。
PASSPORT_EXCHANGE_URL = (
    "https://passport-api.mihoyo.com/account/ma-cn-session/app/exchange"
)
PASSPORT_COOKIE_V2_URL = (
    "https://passport-api.mihoyo.com/account/auth/api/getCookieAccountInfoBySToken"
)
_PASSPORT_APP_ID = "bll8iq97cem8"
SALT_PASSPORT_EXCHANGE = "JwYDpKvLj6MrMqqYU6jTKF17KNO2PXoS"  # 换票接口专用盐
SALT_APP_LOGIN = "IZPgfb0dRPtBeLuFkdDznSZ6f4wWt6y2"  # passport 通用 DS 盐
# 通行证 token 类型：1 stoken / 2 ltoken / 4 cookie_token
TOKEN_TYPE_STOKEN = 1
TOKEN_TYPE_LTOKEN = 2
TOKEN_TYPE_COOKIE_TOKEN = 4
# 同一进程复用同一个 lifecycle_id，模拟官方 App 的会话生命周期。
_PASSPORT_LIFECYCLE_ID = str(uuid.uuid4())
_MAX_ERROR_CODE_DIGITS = 10
# 换票回写的成对字段：(主字段, 对应的 v2 别名)。写回时两代必须同进同退，
# 只更新一代会让旧值留在 Cookie 里被当成可用的备选 token。
_TOKEN_FIELD_PAIRS = (
    ("cookie_token", "cookie_token_v2"),
    ("ltoken", "ltoken_v2"),
)
# 换票返回的 token 只可能是 URL 安全的 base64，用它反推允许的字符集。
_TOKEN_VALUE_PATTERN = re.compile(r"[A-Za-z0-9_\-.=+/]{1,4096}")

# DS 签名 Salt（对齐 MihoyoBBSTools）
# 版本号与 DS 盐是配套的：改 MIYOUSHE_VERSION 必须同时核对 BBS_SALT（miyoushe_bbs.py）
# 与 SALT_DATA，三者错配会让签名静默失效、接口只回「请求异常」。
MIYOUSHE_VERSION = "2.117.0"  # 必须与 _APP_ROLES_DS_SALT 同源升级（MihoyoBBSTools c401f21）
SALT_WEB = "4751cb5557bfad5e249e58462c39fb0a"
SALT_DATA = "t0qEgfub6cvueAPgR5m9aQWWVciEer7v"  # 有 body/query 的请求（x6）

# 验证码重试配置
CAPTCHA_MAX_RETRIES = 3
CAPTCHA_RETRY_DELAY = (6, 15)  # 秒，随机范围


@dataclass(frozen=True)
class MiyousheSessionCapabilities:
    """米游社会话的脱敏能力状态，不包含任何凭据值。"""

    has_uid: bool
    has_cookie_token: bool
    has_stoken: bool
    has_stoken_v2: bool
    has_mid: bool

    @property
    def activity_missing_fields(self) -> tuple[str, ...]:
        """返回实时便笺缺失的必要凭据字段名。"""

        missing = []
        if not self.has_stoken_v2:
            missing.append("stoken_v2")
        if not self.has_mid:
            missing.append("mid")
        return tuple(missing)

    @property
    def activity_ready(self) -> bool:
        """是否具备实时便笺所需的 v2 stoken 能力。"""

        return self.has_uid and not self.activity_missing_fields

    @property
    def activity_reason(self) -> str:
        """返回可展示但不含凭据值的受限原因。"""

        missing = self.activity_missing_fields
        if not self.has_uid:
            return "米游社凭据缺少 UID 字段"
        if not missing:
            return ""
        return f"米游社实时便笺需要完整的 {' 和 '.join(missing)}，当前凭据能力受限"


@dataclass(frozen=True)
class MiyousheSession:
    """一次米游社运行使用的内存会话。"""

    cookies: dict[str, str] = field(repr=False)
    uid: str
    device_id: str = field(repr=False)
    capabilities: MiyousheSessionCapabilities


class _SignOutcome(tuple):
    """签到结果与刷新凭据的兼容返回值。

    新版调用方可继续解包为 ``(result, cookie)``；旧调用方读取
    ``outcome["status"]`` 时仍会得到签到结果字段。
    """

    def __new__(cls, result: dict[str, object], cookie: str):
        return super().__new__(cls, (result, cookie))

    def __getitem__(self, key):
        if isinstance(key, str):
            return super().__getitem__(0)[key]
        return super().__getitem__(key)

    def get(self, key, default=None):
        return super().__getitem__(0).get(key, default)


# 游戏配置（整合 MihoyoBBSTools 全部支持的游戏）
GAME_CONFIG = {
    "hk4e_cn": {
        "name": "原神",
        "act_id": "e202311201442471",
        "sign_url": SIGN_URL,
        "signgame": "hk4e",
        "extra_headers": {
            "x-rpc-signgame": "hk4e",
            "Origin": "https://act.mihoyo.com",
            "Referer": "https://act.mihoyo.com/",
        },
    },
    "hkrpg_cn": {
        "name": "星穹铁道",
        "act_id": "e202304121516551",
        "sign_url": SIGN_URL,
        "signgame": "",
        "extra_headers": {
            "Origin": "https://act.mihoyo.com",
            "Referer": "https://act.mihoyo.com/",
        },
    },
    "nap_cn": {
        "name": "绝区零",
        "act_id": "e202406242138391",
        "sign_url": ZZZ_SIGN_URL,
        "info_url": ZZZ_INFO_URL,
        "home_url": ZZZ_HOME_URL,
        "signgame": "zzz",
        "extra_headers": {
            "x-rpc-signgame": "zzz",
            "Origin": "https://act.mihoyo.com",
            "Referer": "https://act.mihoyo.com/",
            "Host": "act-nap-api.mihoyo.com",
        },
    },
    "bh2_cn": {
        "name": "崩坏学园2",
        "act_id": "e202203291431091",
        "sign_url": SIGN_URL,
        "signgame": "",
        "extra_headers": {
            "Origin": "https://act.mihoyo.com",
            "Referer": "https://act.mihoyo.com/",
        },
    },
    "bh3_cn": {
        "name": "崩坏3",
        "act_id": "e202306201626331",
        "sign_url": SIGN_URL,
        "signgame": "",
        "extra_headers": {
            "Origin": "https://act.mihoyo.com",
            "Referer": "https://act.mihoyo.com/",
        },
    },
    "nxx_cn": {
        "name": "未定事件簿",
        "act_id": "e202202251749321",
        "sign_url": SIGN_URL,
        "signgame": "",
        "extra_headers": {
            "Origin": "https://act.mihoyo.com",
            "Referer": "https://act.mihoyo.com/",
        },
    },
}

# 通用请求头（对齐 MihoyoBBSTools 游戏社区 headers）
BASE_HEADERS = {
    "Accept": "application/json, text/plain, */*",
    "Origin": "https://webstatic.mihoyo.com",
    "x-rpc-app_version": MIYOUSHE_VERSION,
    "User-Agent": "Mozilla/5.0 (Linux; Android 12; Unspecified Device) "
    "AppleWebKit/537.36 (KHTML, like Gecko) "
    "Version/4.0 Chrome/103.0.5060.129 Mobile Safari/537.36 "
    f"miHoYoBBS/{MIYOUSHE_VERSION}",
    "x-rpc-client_type": "5",
    "Referer": "https://act.mihoyo.com/",
    "Accept-Encoding": "gzip, deflate",
    "Accept-Language": "zh-CN,en-US;q=0.8",
    "X-Requested-With": "com.mihoyo.hyperion",
    "x-rpc-channel": "miyousheluodi",
    "Connection": "keep-alive",
    "Content-Type": "application/json;charset=utf-8",
}


# ==================== 工具函数 ====================


class _RiskControlError(Exception):
    """风控异常：API 返回空响应或非 JSON 内容"""

    pass


def _log_miyoushe_exception(stage: str, error: Exception) -> str:
    """按异常类型记录米游社失败，并返回安全的非空原因。"""

    expected = isinstance(
        error,
        (
            _RiskControlError,
            ValueError,
            httpx.HTTPError,
            TimeoutError,
            ConnectionError,
        ),
    )
    reason = format_exception_reason(
        error,
        stage=stage,
        include_message=expected,
    )
    if expected:
        logger.warning(reason)
    else:
        logger.exception(f"{stage}程序异常")
    return reason


def _safe_json_parse(response: httpx.Response) -> dict[str, object]:
    """安全解析 API 响应 JSON

    区分 HTTP 失败、空响应及 JSON 格式错误，不把所有异常都当成账号风控。

    Args:
        response: httpx 响应对象

    Returns:
        解析后的 JSON 字典

    Raises:
        httpx.HTTPStatusError: 上游 HTTP 请求失败
        ValueError: 上游未返回有效的 JSON 对象
    """
    response.raise_for_status()
    text = response.text.strip()
    if not text:
        raise ValueError("米游社接口返回空响应（HTTP 200），请查看请求日志")
    try:
        data = response.json()
    except ValueError:
        raise ValueError("米游社接口未返回 JSON，请查看请求日志中的 HTTP 状态") from None
    if not isinstance(data, dict):
        raise ValueError("米游社接口返回的 JSON 结构无效")
    return data


def _coerce_retcode(value: object) -> int | None:
    """把上游 retcode 归一成整数，兼容字符串/浮点漂移。

    bool、空值与不可解析文本一律返回 None（视为未提供业务码），避免 "0"、
    "-5003" 这类合法结果因为类型不同被误判成失败。
    """

    if isinstance(value, bool) or value is None:
        return None
    if isinstance(value, int):
        return value
    if isinstance(value, float):
        return int(value) if math.isfinite(value) else None
    if isinstance(value, str):
        try:
            return int(float(value.strip()))
        except ValueError:
            return None
    return None


def _parse_cookie(cookie_str: str) -> Dict[str, str]:
    """解析 cookie 字符串为字典"""
    cookies: Dict[str, str] = {}
    for item in cookie_str.split(";"):
        item = item.strip()
        if "=" in item:
            key, value = item.split("=", 1)
            cookies[key.strip()] = value.strip()
    return cookies


def _build_cookie_str(cookies: Dict[str, str]) -> str:
    """将 cookie 字典序列化为字符串"""
    return "; ".join(f"{k}={v}" for k, v in cookies.items())


def merge_miyoushe_cookie_update(cookie: str, updated_cookie: str) -> str:
    """合并刷新结果，避免新增 Cookie 字段时丢失原始认证字段。"""
    current = _parse_cookie(cookie)
    refreshed = _parse_cookie(updated_cookie)
    if not refreshed:
        return cookie
    if not current:
        return updated_cookie

    merged = current.copy()
    for key, value in refreshed.items():
        if value:
            merged[key] = value
    return _build_cookie_str(merged)


def _generate_ds(body: str = "", query: str = "", *, app: bool = False) -> str:
    """生成 DS (Dynamic Secret) 签名

    对齐 MihoyoBBSTools：网页端游戏签到统一使用不带参数的 DS，
    与 x-rpc-client_type=5 配套；带 body/query 的 DS2 保留给需要它的调用方。

    Args:
        body: 请求体 JSON 字符串
        query: URL 查询参数字符串

    Returns:
        DS 签名字符串，格式 "t,r,md5hash"
    """
    t = str(int(time.time()))
    r = (
        str(random.randint(100001, 200000))
        if body or query
        else "".join(random.choices(string.ascii_lowercase + string.digits, k=6))
    )

    if body or query:
        salt = SALT_DATA
        raw = f"salt={salt}&t={t}&r={r}&b={body}&q={query}"
    else:
        salt = _APP_ROLES_DS_SALT if app else SALT_WEB
        raw = f"salt={salt}&t={t}&r={r}"

    md5_hash = hashlib.md5(raw.encode()).hexdigest()
    return f"{t},{r},{md5_hash}"


def _generate_device_id(cookie: str) -> str:
    """生成确定性 device_id

    优先以 cookie 中的米游社 UID（stuid 等）为种子，保证同一账号在
    token 刷新（cookie 串变化）后设备指纹保持稳定，避免触发风控；
    无法提取 UID 时退回以整个 cookie 串为种子。
    与 MihoyoBBSTools 的设备指纹策略一致。

    Args:
        cookie: cookie 字符串

    Returns:
        UUID 字符串
    """
    try:
        seed = _get_stuid(_parse_cookie(cookie)) or cookie
    except Exception:
        seed = cookie
    return str(uuid.uuid3(uuid.NAMESPACE_URL, seed))


def _get_stuid(cookies: Dict[str, str]) -> str:
    """从 cookie 中提取米游社 UID

    按优先级依次检查：stuid, stuid_v2, ltuid, account_id, login_uid,
    ltuid_v2, account_id_v2
    """
    for key in (
        "stuid",
        "stuid_v2",
        "ltuid",
        "account_id",
        "login_uid",
        "ltuid_v2",
        "account_id_v2",
    ):
        if key in cookies and cookies[key]:
            return cookies[key]
    return ""


def _ensure_uid_aliases(cookies: Dict[str, str], uid: str) -> None:
    """补全所有 UID 别名字段，确保 API 能识别

    米游社 API 可能检查 ltuid、account_id 等特定字段名，
    统一注入所有别名以最大程度兼容。
    """
    existing = _get_stuid(cookies)
    if existing and uid and existing != uid:
        # 换票返回的 UID 与凭据内已有 UID 不一致时不能混写：混号 Cookie 会被
        # 后续签到当成另一个账号，还会随凭据回写持久化下去。
        logger.warning("换票返回的 UID 与凭据内 UID 不一致，保留凭据原值")
        return
    for key in ("stuid", "ltuid", "account_id", "login_uid"):
        if key not in cookies or not cookies[key]:
            cookies[key] = uid


def _ensure_auth_aliases(cookies: Dict[str, str]) -> None:
    """将 Passport v2 认证字段补齐为签到接口兼容的旧字段名。"""
    aliases = {
        "cookie_token_v2": "cookie_token",
        "stoken_v2": "stoken",
        "ltoken_v2": "ltoken",
        "mid_v2": "mid",
        "ltmid_v2": "mid",
        "account_mid_v2": "mid",
    }
    for source, target in aliases.items():
        if not cookies.get(target) and cookies.get(source):
            cookies[target] = cookies[source]


def prepare_miyoushe_session(cookie: str) -> MiyousheSession:
    """统一解析米游社 Cookie、认证别名、设备 ID 和脱敏能力。"""

    cookies = _parse_cookie(cookie)
    _ensure_auth_aliases(cookies)
    uid = _get_stuid(cookies)
    stoken = str(cookies.get("stoken") or "").strip()
    stoken_v2 = str(cookies.get("stoken_v2") or "").strip()
    capabilities = MiyousheSessionCapabilities(
        has_uid=bool(uid),
        has_cookie_token=bool(cookies.get("cookie_token")),
        has_stoken=bool(stoken),
        has_stoken_v2=bool(stoken_v2 or stoken.startswith("v2_")),
        has_mid=bool(cookies.get("mid")),
    )
    return MiyousheSession(
        cookies=cookies,
        uid=uid,
        device_id=_generate_device_id(cookie),
        capabilities=capabilities,
    )


def validate_miyoushe_cookie(cookie: str) -> None:
    """校验米游社凭据包含签到所需的 UID 和认证字段。"""

    session = prepare_miyoushe_session(cookie)
    if not session.capabilities.has_uid:
        raise ValueError("Cookie 缺少 UID 字段")
    if session.capabilities.has_cookie_token:
        return
    if session.capabilities.has_stoken and session.capabilities.has_mid:
        return
    if session.capabilities.has_stoken:
        raise ValueError("stoken Cookie 缺少 mid 字段")
    raise ValueError("Cookie 缺少认证字段 (cookie_token 或 stoken)")


async def probe_miyoushe_credential(
    cookie: str, *, proxy: str | None = None, timeout: float = 5.0
) -> tuple[str, str]:
    """只读取一次游戏角色列表，验证米游社 Cookie 是否仍被上游接受。"""

    try:
        session = prepare_miyoushe_session(cookie)
        validate_miyoushe_cookie(cookie)
    except ValueError as exc:
        return "invalid", str(exc)

    try:
        async with network.client(
            proxy=proxy, trust_env=False, timeout=timeout
        ) as client:
            response = await fetch_miyoushe_role_response(
                client,
                dict(session.cookies),
                device_id=session.device_id,
                timeout=timeout,
                proxy=proxy,
            )
    except (httpx.TimeoutException, httpx.NetworkError, httpx.ProxyError):
        return "unknown", "网络异常，暂时无法校验米游社凭据"
    except Exception as exc:
        logger.warning("探测米游社凭据失败：{}", exc)
        return "unknown", "米游社凭据校验失败，请稍后重试"

    code = _role_response_retcode(response)
    if code == 0:
        return "valid", ""
    if code == -100:
        return "invalid", "米游社登录状态已失效"
    return "unknown", "米游社接口暂时无法确认凭据状态"


# ==================== Token 派生 ====================


def _passport_exchange_ds(body: str) -> str:
    """生成换票接口 DS；b 必须是实际发送的 JSON 字节，服务端会原样重算。"""

    timestamp = str(int(time.time()))
    nonce = "".join(random.choices(string.ascii_lowercase + string.digits, k=6))
    digest = hashlib.md5(
        f"salt={SALT_PASSPORT_EXCHANGE}&t={timestamp}&r={nonce}&b={body}&q=".encode()
    ).hexdigest()
    return f"{timestamp},{nonce},{digest}"


def _passport_ds() -> str:
    """生成 passport 通用 DS（无体无查询）。"""

    timestamp = str(int(time.time()))
    nonce = "".join(random.choices(string.ascii_letters, k=6))
    digest = hashlib.md5(
        f"salt={SALT_APP_LOGIN}&t={timestamp}&r={nonce}".encode()
    ).hexdigest()
    return f"{timestamp},{nonce},{digest}"


def _passport_exchange_headers(device_id: str, ds: str) -> Dict[str, str]:
    """通行证换票请求头，与米游社 App 的换票请求保持一致。"""

    return {
        "Accept": "application/json, text/plain, */*",
        "Content-Type": "application/json",
        "DS": ds,
        "User-Agent": "Mozilla/5.0 (Linux; Android 12; Unspecified Device) "
        "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 "
        "Chrome/103.0.5060.129 Mobile Safari/537.36 miHoYoBBS/2.106.2",
        "x-rpc-app_id": _PASSPORT_APP_ID,
        "x-rpc-app_version": "2.106.2",
        "x-rpc-client_type": "2",
        "x-rpc-game_biz": "bbs_cn",
        "x-rpc-sdk_version": "2.44.0",
        "x-rpc-account_version": "2.44.0",
        "x-rpc-device_id": device_id,
        "x-rpc-lifecycle_id": _PASSPORT_LIFECYCLE_ID,
    }


class _TokenExchangeError(ValueError):
    """换票链路错误：只保留阶段、错误类别和数值错误码，不带上游正文。"""

    def __init__(
        self, stage: str, category: str, retcode: object | None = None
    ) -> None:
        self.stage = stage
        self.category = category
        self.retcode = _normalize_error_code(retcode)
        message = f"{stage} 失败: {category}"
        if self.retcode:
            message += f"（错误码 {self.retcode}）"
        super().__init__(message)


def _normalize_error_code(value: object) -> str:
    """只保留合法整数或约定长度内的十进制数字串，其余错误码一律省略。

    上游 message/retcode 都可能被中间设备改写成任意文本，把原值拼进用户
    可见文案等于把第三方内容回显给客户端，因此非数字一律丢弃。
    """

    if isinstance(value, bool):
        return ""
    if isinstance(value, int):
        text = str(value)
    elif isinstance(value, str):
        text = value.strip()
    else:
        return ""

    sign = text[:1] if text[:1] in ("+", "-") else ""
    digits = text[len(sign) :]
    if (
        not digits
        or len(digits) > _MAX_ERROR_CODE_DIGITS
        or not digits.isascii()
        or not digits.isdigit()
    ):
        return ""
    return text


def _as_token_exchange_error(stage: str, error: Exception) -> _TokenExchangeError:
    """把换票链路的任意异常收成固定原因，避免上游正文进入日志或签到结果。"""

    if isinstance(error, _TokenExchangeError):
        # 内层 stage（如「ltoken 换票」）比调用方的粗粒度阶段更精确：两段都留下。
        # 只用外层会查不到源头，只用内层会丢掉调用方上下文。
        combined = stage if error.stage == stage else f"{stage}（{error.stage}）"
        return _TokenExchangeError(combined, error.category, error.retcode or None)
    if isinstance(error, _RiskControlError):
        return _TokenExchangeError(stage, "上游返回空响应或非 JSON 响应")
    if isinstance(error, httpx.HTTPStatusError):
        # HTTP 状态码是数字，可以回显；响应正文一律不碰。
        return _TokenExchangeError(
            stage, f"上游返回 HTTP {error.response.status_code}"
        )
    if isinstance(error, (httpx.TimeoutException, TimeoutError)):
        return _TokenExchangeError(stage, "请求超时")
    if isinstance(error, (httpx.HTTPError, ConnectionError, OSError)):
        return _TokenExchangeError(stage, "网络请求异常")
    if isinstance(error, ValueError):
        # 换票链路里的 ValueError 只来自响应解析（空响应/非 JSON/结构无效）。
        return _TokenExchangeError(stage, "上游返回空响应或非 JSON 响应")
    return _TokenExchangeError(stage, "换票链路异常")


# 换票链路能预期的失败只有网络、解析与业务码三类。收窄到这个范围，
# 让 AttributeError/AssertionError 这类真 bug 冒到顶层被当成内部异常记下来，
# 而不是被静默记成一条「上游业务错误」，把排障线索抹掉。
_TOKEN_EXCHANGE_ERRORS = (
    _TokenExchangeError,
    _RiskControlError,
    httpx.HTTPError,
    OSError,
    TimeoutError,
    ValueError,
)


def _clean_token_value(value: object, stage: str, field: str) -> str:
    """校验换票拿到的 token 字符集，避免 `;` 之类的分隔符污染 Cookie 串。

    Cookie 是 `k=v; k=v` 拼接出来的，token 里带分号就能在回写后注入一个额外的
    键值对，让后续请求读到伪造的 UID。上游 token 只可能是 URL 安全的 base64，
    这里按该字符集校验，不合格按换票失败处理。
    """

    token = str(value or "").strip()
    if not token:
        raise _TokenExchangeError(stage, f"返回数据无 {field}")
    if not _TOKEN_VALUE_PATTERN.fullmatch(token):
        raise _TokenExchangeError(stage, "返回数据格式无效")
    return token


def _token_from_response(
    rsp: dict[str, object], stage: str, field: str
) -> tuple[str, str]:
    """从派生响应里取出指定 token 和 uid，字段缺失按失败处理。"""

    # 成功判定与签到主流程共用 _coerce_retcode：上游把 retcode 写成 0.0 这类
    # 浮点形态时，只认字符串 "0" 的旧写法会误判成业务失败并丢掉错误码。
    if _coerce_retcode(rsp.get("retcode")) != 0:
        raise _TokenExchangeError(
            stage, "上游业务错误", _normalize_error_code(rsp.get("retcode")) or None
        )
    data = rsp.get("data")
    if not isinstance(data, dict):
        # data 为 null 是上游表示"该凭据不可派生"的常见形态，按派生失败处理，
        # 而不是让 .get 在 None 上抛 AttributeError 把原因变成程序异常。
        raise _TokenExchangeError(stage, "返回数据格式无效")
    token = _clean_token_value(data.get(field), stage, field)
    uid = str(data.get("uid") or "").strip()
    return token, uid


async def _exchange_passport_token(
    stoken: str,
    mid: str,
    token_type: int,
    device_id: str,
    proxy: str | None = None,
) -> str:
    """用 stoken_v2 + mid 在通行证换票接口换一个指定类型的 token。"""

    body = json.dumps(
        {
            "dst_token_type": token_type,
            "src_token": {"token": stoken, "token_type": TOKEN_TYPE_STOKEN},
            "mid": mid,
        },
        separators=(",", ":"),
        ensure_ascii=False,
    )
    headers = _passport_exchange_headers(device_id, _passport_exchange_ds(body))
    resolved_proxy = proxy if proxy is not None else network.proxy
    try:
        async with network.client(proxy=resolved_proxy, trust_env=False) as client:
            response = await client.post(
                PASSPORT_EXCHANGE_URL,
                headers=headers,
                content=body.encode("utf-8"),
                timeout=30.0,
            )
            rsp = _safe_json_parse(response)
    except _TOKEN_EXCHANGE_ERRORS as error:
        raise _as_token_exchange_error("通行证换票", error) from None

    if _coerce_retcode(rsp.get("retcode")) != 0:
        code = _normalize_error_code(rsp.get("retcode"))
        raise _TokenExchangeError("通行证换票", "上游业务错误", code or None)
    data = rsp.get("data")
    if not isinstance(data, dict):
        # 与派生接口同一套语义：data 为 null 表示该凭据不可换票。
        raise _TokenExchangeError("通行证换票", "返回数据格式无效")
    token = data.get("token")
    value = token.get("token") if isinstance(token, dict) else None
    return _clean_token_value(value, "通行证换票", "token")


async def _derive_cookie_token_by_passport(
    stoken: str, mid: str, stuid: str, device_id: str, proxy: str | None
) -> tuple[str, str]:
    """passport 域的派生接口（api-takumi 判废后同构域名）。"""

    stage = "passport 派生 cookie_token"
    headers = {
        "Accept": "application/json, text/plain, */*",
        "DS": _passport_ds(),
        "x-rpc-app_id": _PASSPORT_APP_ID,
        "x-rpc-client_type": "1",
        "x-rpc-device_id": device_id,
        "x-rpc-game_biz": "bbs_cn",
        "x-rpc-app_version": "2.63.1",
        "User-Agent": "Hyperion/275 CFNetwork/1402.0.8 Darwin/22.2.0",
    }
    resolved_proxy = proxy if proxy is not None else network.proxy
    try:
        async with network.client(proxy=resolved_proxy, trust_env=False) as client:
            response = await client.get(
                PASSPORT_COOKIE_V2_URL,
                headers=headers,
                cookies={"stoken": stoken, "mid": mid, "stuid": stuid},
                timeout=30.0,
            )
            rsp = _safe_json_parse(response)
    except _TOKEN_EXCHANGE_ERRORS as error:
        raise _as_token_exchange_error(stage, error) from None
    return _token_from_response(rsp, stage, "cookie_token")


async def _derive_cookie_token_by_takumi(
    stoken: str, mid: str, stuid: str, device_id: str, proxy: str | None
) -> tuple[str, str]:
    """旧的 api-takumi 派生接口，仅作最后兜底。"""

    stage = "旧版派生 cookie_token"
    headers = BASE_HEADERS.copy()
    headers["x-rpc-device_id"] = device_id
    resolved_proxy = proxy if proxy is not None else network.proxy
    try:
        async with network.client(proxy=resolved_proxy, trust_env=False) as client:
            response = await client.get(
                PASSPORT_COOKIE_URL,
                headers=headers,
                cookies={"stoken": stoken, "mid": mid, "stuid": stuid},
                timeout=30.0,
            )
            rsp = _safe_json_parse(response)
    except _TOKEN_EXCHANGE_ERRORS as error:
        raise _as_token_exchange_error(stage, error) from None
    return _token_from_response(rsp, stage, "cookie_token")


def _remember_v2_token(tokens: dict[str, str], field: str, value: str) -> None:
    """写入 token，并在值带 v2_ 前缀时同时补上 v2 字段。"""

    tokens[field] = value
    if value.startswith("v2_"):
        tokens[f"{field}_v2"] = value


async def derive_miyoushe_tokens(
    stoken: str,
    mid: str,
    stuid: str,
    proxy: str | None = None,
) -> dict[str, str]:
    """用 stoken_v2 + mid 换取签到可用的凭据。

    优先走通行证 V2 换票：dst_token_type=4 换 cookie_token_v2，顺带用 2 换
    ltoken_v2。换票失败时依次回退到 passport 域和旧 takumi 域的派生接口。
    返回的字典只含非空字段：cookie_token / cookie_token_v2 / ltoken /
    ltoken_v2 / uid，调用方按需写回 Cookie。
    """

    device_id = _generate_device_id(stoken + mid)
    tokens: dict[str, str] = {}
    failures: list[str] = []

    # 1) 通行证换票：旧派生通道被判废后的正路。
    try:
        value = await _exchange_passport_token(
            stoken, mid, TOKEN_TYPE_COOKIE_TOKEN, device_id, proxy
        )
        _remember_v2_token(tokens, "cookie_token", value)
    except _TOKEN_EXCHANGE_ERRORS as error:
        failures.append(str(_as_token_exchange_error("通行证换票", error)))

    if tokens.get("cookie_token"):
        # ltoken 一起换；失败不影响签到，只用于 -100 时的兜底替换。
        try:
            value = await _exchange_passport_token(
                stoken, mid, TOKEN_TYPE_LTOKEN, device_id, proxy
            )
            _remember_v2_token(tokens, "ltoken", value)
        except _TOKEN_EXCHANGE_ERRORS as error:
            logger.info(
                "通行证换票 ltoken 失败，签到继续: "
                f"{_as_token_exchange_error('ltoken 换票', error)}"
            )

    # 2) passport 域派生
    if not tokens.get("cookie_token"):
        try:
            value, uid = await _derive_cookie_token_by_passport(
                stoken, mid, stuid, device_id, proxy
            )
            _remember_v2_token(tokens, "cookie_token", value)
            if uid:
                tokens["uid"] = uid
        except _TOKEN_EXCHANGE_ERRORS as error:
            failures.append(
                str(_as_token_exchange_error("passport 派生 cookie_token", error))
            )

    # 3) 旧 takumi 域派生（兜底）
    if not tokens.get("cookie_token"):
        try:
            value, uid = await _derive_cookie_token_by_takumi(
                stoken, mid, stuid, device_id, proxy
            )
            _remember_v2_token(tokens, "cookie_token", value)
            if uid:
                tokens["uid"] = uid
        except _TOKEN_EXCHANGE_ERRORS as error:
            failures.append(
                str(_as_token_exchange_error("旧版派生 cookie_token", error))
            )

    derived_uid = tokens.get("uid", "")
    if derived_uid and derived_uid != stuid:
        # 派生接口有时会返回另一个账号的 uid。此时 token 与 Cookie 里的
        # stuid 不同源，写回会把两个账号混成一份凭据，必须整次拒绝。
        raise ValueError("换票返回的 UID 与 Cookie 不一致，已拒绝写回")

    if not tokens.get("cookie_token"):
        for failure in failures:
            logger.debug(f"换票回退链路失败: {failure}")
        # 用户可见文案只留第一条（换票主链路）的原因：三条 stage 全拼进去
        # 会把内部接口名铺满提示，真正该看的主因反而被埋掉。
        detail = failures[0] if failures else "上游未返回 cookie_token"
        raise ValueError(f"派生 cookie_token 失败: {detail}")

    logger.debug("成功用 stoken 换取签到凭据")
    return tokens


async def derive_miyoushe_cookie_token(
    stoken: str,
    mid: str,
    stuid: str,
    proxy: str | None = None,
) -> tuple[str, str]:
    """兼容旧调用方：只返回 (cookie_token, uid)。"""

    tokens = await derive_miyoushe_tokens(stoken, mid, stuid, proxy=proxy)
    return tokens["cookie_token"], tokens.get("uid", "")


def apply_miyoushe_token_updates(
    cookies: Dict[str, str], tokens: dict[str, str]
) -> None:
    """把换票得到的字段写回 Cookie，只认已知字段，避免把 uid 混进 Cookie。

    云原神与签到两条链路共用这一份字段清单：上游新增字段时只改这里，
    避免两处写回逻辑各自漂移。

    成对字段必须同进同退：换票只回一代 token 时，对侧残留的旧值会被 -100
    续签当成「另一代可用 token」再发一轮，白白消耗风控额度。因此换到的新值
    带 v2_ 前缀就把 v2 字段一并写成同一个值（服务端两代都认），只是旧格式时
    则删掉对侧，不能把旧格式值塞进 v2 槽位伪造第二代。

    整对都没刷新（tokens 里没有该主字段）时保留原值：那可能是另一条链路换到的
    仍然有效的另一代凭据，删掉只会让 -100 续签少一个可用备选。
    """

    for key, alias in _TOKEN_FIELD_PAIRS:
        value = tokens.get(key)
        if not value:
            continue
        cookies[key] = value
        refreshed_alias = tokens.get(alias) or (
            value if value.startswith("v2_") else ""
        )
        if refreshed_alias:
            cookies[alias] = refreshed_alias
        else:
            cookies.pop(alias, None)


# ==================== 签到主流程 ====================


async def miyoushe_sign_in(
    cookie: str,
    proxy: str | None = None,
    *,
    account_name: str = "",
    account_uid: str = "",
    on_credential_update: Callable[[str], Awaitable[None]] | None = None,
) -> list[dict[str, object]]:
    """米游社社区签到

    支持多种 cookie 认证策略：
    1. cookie_token + UID → 直接使用
    2. cookie_token_v2 + UID → 兼容 Passport/二维码登录凭据
    3. stoken_v2 + mid + UID → 派生 cookie_token 后使用
    4. stoken_v1 + UID → 暂不支持派生（需 mid），日志提示

    Args:
        cookie: cookie 字符串，至少包含 UID 字段 + (cookie_token 或 stoken)
        proxy: 代理地址
        account_name: AUTO-MAS 账号组别名
        account_uid: AUTO-MAS 账号组 UUID
        on_credential_update: 凭据被替换后的可选回写回调

    Returns:
        签到结果列表，每项包含 account, game, platform, status, reward, reason
    """
    results = []
    updated_cookie = ""

    async def report_credential_update() -> None:
        if on_credential_update is None or not updated_cookie:
            return
        try:
            await on_credential_update(updated_cookie)
        except Exception as e:
            _log_miyoushe_exception("米游社凭据回写失败", e)

    session = prepare_miyoushe_session(cookie)
    cookies = dict(session.cookies)
    stuid = session.uid
    device_id = session.device_id

    if not stuid:
        logger.warning("Cookie 缺少 UID 字段 (stuid/ltuid/account_id)")
        return [
            {
                "account": "未知/米游社",
                "game": "米游社",
                "platform": "米游社",
                "status": "失败",
                "reward": "",
                "reason": "Cookie 缺少 UID 字段",
            }
        ]

    # ---- 认证策略选择 ----
    effective_cookies = cookies.copy()
    exchange_updated = False

    if cookies.get("cookie_token") or cookies.get("cookie_token_v2"):
        # 策略 1/2: QR/Passport 可能只返回 cookie_token_v2。旧字段已经在
        # prepare_miyoushe_session 的别名补齐里填好，这里只需要走认证分支；
        # 不要再补一次，否则等于用同一个值覆盖自己，掩盖真实来源。
        logger.debug("使用 cookie_token/cookie_token_v2 + UID 认证")
    elif cookies.get("stoken") and cookies.get("mid"):
        # 策略 3: stoken_v2 + mid，换票拿 cookie_token / cookie_token_v2
        logger.info("缺少 cookie_token，尝试用 stoken 换票")
        try:
            tokens = await derive_miyoushe_tokens(
                cookies["stoken"],
                cookies["mid"],
                stuid,
                proxy,
            )
            apply_miyoushe_token_updates(effective_cookies, tokens)
            if tokens.get("uid"):
                _ensure_uid_aliases(effective_cookies, tokens["uid"])
            exchange_updated = True
        except Exception as e:
            reason = _log_miyoushe_exception(
                "从 stoken 换取 cookie_token 失败",
                e,
            )
            return [
                {
                    "account": f"{stuid}/米游社",
                    "game": "米游社",
                    "platform": "米游社",
                    "status": "失败",
                    "reward": "",
                    "reason": reason,
                }
            ]
    elif cookies.get("stoken"):
        # 策略 4: stoken_v1 无 mid，无法派生
        logger.warning(
            "仅有 v1 stoken 但缺少 mid，无法派生 cookie_token，请补充完整 cookie"
        )
        return [
            {
                "account": f"{stuid}/米游社",
                "game": "米游社",
                "platform": "米游社",
                "status": "失败",
                "reward": "",
                "reason": "缺少 cookie_token 和 mid，无法完成认证",
            }
        ]
    else:
        logger.warning("Cookie 缺少认证字段 (cookie_token 或 stoken)")
        return [
            {
                "account": f"{stuid}/米游社",
                "game": "米游社",
                "platform": "米游社",
                "status": "失败",
                "reward": "",
                "reason": "Cookie 缺少认证字段 (cookie_token 或 stoken)",
            }
        ]

    # 补全 UID 别名
    _ensure_uid_aliases(effective_cookies, stuid)
    effective_cookie = _build_cookie_str(effective_cookies)
    # 换票得到的凭据在这里才拍快照：上面的别名补齐可能刚补上 stuid/account_id，
    # 提前拍会存下一份缺 UID 的 Cookie，下次签到又被判缺 UID。
    if exchange_updated:
        updated_cookie = effective_cookie

    # 获取游戏角色列表
    async def on_role_cookie_update(serialized: str) -> None:
        nonlocal effective_cookie, updated_cookie
        effective_cookie = merge_miyoushe_cookie_update(effective_cookie, serialized)
        updated_cookie = effective_cookie

    try:
        roles = await _get_game_roles(
            effective_cookie,
            proxy=proxy,
            device_id=device_id,
            on_cookie_update=on_role_cookie_update,
        )
    except _RiskControlError:
        logger.warning("获取米游社游戏角色被风控")
        await report_credential_update()
        results.append(
            {
                "account": f"{stuid}/米游社",
                "game": "米游社",
                "platform": "米游社",
                "status": "风控",
                "reward": "",
                "reason": "账号被风控，接口返回异常",
            }
        )
        return results
    except Exception as e:
        reason = _log_miyoushe_exception("获取米游社游戏角色失败", e)
        await report_credential_update()
        results.append(
            {
                "account": f"{stuid}/米游社",
                "game": "米游社",
                "platform": "米游社",
                "status": "失败",
                "reward": "",
                "reason": reason,
            }
        )
        return results

    if not roles:
        logger.warning("未找到米游社绑定的游戏角色")
        await report_credential_update()
        return results

    # 逐游戏执行社区签到
    for index, role in enumerate(roles):
        game_biz = role.get("game_biz", "")
        region = role.get("region", "")
        game_uid = role.get("game_uid", "")
        nickname = role.get("nickname", "")

        game_cfg = GAME_CONFIG.get(game_biz)
        if not game_cfg:
            continue

        # account 格式: 别名/昵称(uid)
        account = (
            f"{nickname}/{nickname}({game_uid})" if game_uid else f"{nickname}/米游社"
        )

        # 检查今日是否已签到，并解析已签到日的奖励
        try:
            sign_info = await _fetch_miyoushe_sign_info(
                effective_cookie,
                game_cfg,
                region,
                game_uid,
                proxy=proxy,
                device_id=device_id,
            )
            is_signed = bool(sign_info and sign_info.get("is_sign"))
            if is_signed:
                sign_day = _parse_miyoushe_sign_day(
                    sign_info.get("total_sign_day") if sign_info else None
                )
                reward = (
                    await _fetch_miyoushe_sign_reward(
                        effective_cookie,
                        game_cfg,
                        sign_day,
                        proxy=proxy,
                        device_id=device_id,
                    )
                    if sign_day
                    else ""
                )
                results.append(
                    {
                        "account": account,
                        "game": game_cfg["name"],
                        "platform": "米游社",
                        "status": "已签到",
                        "reward": reward,
                        "reason": "",
                    }
                )
                logger.info(f"{account} {game_cfg['name']} 今日已签到")
                continue
        except _RiskControlError:
            results.append(
                {
                    "account": account,
                    "game": game_cfg["name"],
                    "platform": "米游社",
                    "status": "风控",
                    "reward": "",
                    "reason": "账号被风控，签到接口返回异常",
                }
            )
            logger.warning(f"{account} {game_cfg['name']} 账号被风控")
            continue
        except Exception as e:
            _log_miyoushe_exception("检查米游社签到状态失败", e)

        # 执行签到
        try:
            sign_result, refreshed_cookie = await _do_sign(
                effective_cookie,
                game_cfg,
                region,
                game_uid,
                account,
                proxy=proxy,
                device_id=device_id,
                game_biz=game_biz,
            )
            if (
                str(sign_result.get("status") or "").strip()
                in COMMUNITY_SIGN_SUCCESS_STATUSES
                and not str(sign_result.get("reward") or "").strip()
            ):
                # 签到响应已带 award 时直接使用，省掉两次状态/奖励查询。
                reward_cookie = refreshed_cookie or effective_cookie
                try:
                    sign_info = await _fetch_miyoushe_sign_info(
                        reward_cookie,
                        game_cfg,
                        region,
                        game_uid,
                        proxy=proxy,
                        device_id=device_id,
                    )
                    sign_day = _parse_miyoushe_sign_day(
                        sign_info.get("total_sign_day") if sign_info else None
                    )
                    if sign_day:
                        reward = await _fetch_miyoushe_sign_reward(
                            reward_cookie,
                            game_cfg,
                            sign_day,
                            proxy=proxy,
                            device_id=device_id,
                        )
                        if reward:
                            sign_result["reward"] = reward
                except Exception as e:
                    logger.debug(f"解析{game_cfg['name']}签到奖励失败: {e}")
            results.append(sign_result)
            # cookie_token 过期被刷新后，同一轮后续游戏复用新 cookie，
            # 避免每个游戏重复走派生接口增加风控概率。
            if refreshed_cookie and refreshed_cookie != effective_cookie:
                effective_cookie = refreshed_cookie
                updated_cookie = refreshed_cookie
        except _RiskControlError:
            results.append(
                {
                    "account": account,
                    "game": game_cfg["name"],
                    "platform": "米游社",
                    "status": "风控",
                    "reward": "",
                    "reason": "账号被风控，签到接口返回异常",
                }
            )
            logger.warning(f"{account} {game_cfg['name']} 签到时被风控")
        except Exception as e:
            reason = _log_miyoushe_exception(
                f"{game_cfg['name']}签到失败",
                e,
            )
            results.append(
                {
                    "account": account,
                    "game": game_cfg["name"],
                    "platform": "米游社",
                    "status": "失败",
                    "reward": "",
                    "reason": reason,
                }
            )

        # 间隔防风控。原 2-8 秒会把单账号 4 个游戏拖到 15 秒以上；
        # 收紧到 1-3 秒，仍保留随机间隔，触发 1034 时由 _do_sign 的
        # 6-15 秒退避重试兜底。
        if index < len(roles) - 1:
            await asyncio.sleep(random.uniform(1.0, 3.0))

    await report_credential_update()

    return results


def _role_response_retcode(response: httpx.Response) -> int | None:
    """读取角色接口返回码；风控页等非 JSON 响应返回 None。"""

    try:
        payload = response.json()
    except ValueError:
        return None
    if not isinstance(payload, dict):
        return None
    return _coerce_retcode(payload.get("retcode"))


async def fetch_miyoushe_role_response(
    client: httpx.AsyncClient,
    cookies: dict[str, str],
    *,
    device_id: str,
    timeout: float,
    proxy: str | None = None,
    on_cookie_update: Callable[[str], Awaitable[None]] | None = None,
) -> httpx.Response:
    """按凭据形态选择角色接口：网页 Cookie 优先，失败时按需换票刷新。

    扫码换票后一定有 cookie_token，网页接口最稳；把 stoken_v2 塞进
    getGameRolesByStoken 的 stoken Cookie 会被判 -100（登录状态失效），
    所以 App 会话只作最后兜底；网页 -100 时先尝试换票刷新再重试网页。
    """

    headers = {**BASE_HEADERS, "x-rpc-device_id": device_id}
    uid = _get_stuid(cookies)
    legacy_stoken = cookies.get("stoken", "")
    stoken = cookies.get("stoken_v2") or (
        legacy_stoken if legacy_stoken.startswith("v2_") else ""
    )
    mid = cookies.get("mid", "")
    refreshed = False

    def current_cookie_token() -> str:
        return cookies.get("cookie_token") or cookies.get("cookie_token_v2") or ""

    async def refresh_cookie_token() -> bool:
        nonlocal refreshed
        if refreshed or not (uid and stoken and mid):
            return False
        try:
            tokens = await derive_miyoushe_tokens(stoken, mid, uid, proxy)
        except ValueError as error:
            _log_miyoushe_exception("角色接口换票刷新失败", error)
            return False
        apply_miyoushe_token_updates(cookies, tokens)
        if tokens.get("uid"):
            _ensure_uid_aliases(cookies, tokens["uid"])
        refreshed = True
        if on_cookie_update is not None:
            try:
                await on_cookie_update(_build_cookie_str(cookies))
            except Exception as error:
                _log_miyoushe_exception("角色接口刷新凭据回写失败", error)
        return True

    web_response: httpx.Response | None = None
    web_code: int | None = None

    if uid:
        # 旧凭据只有 stoken_v2 + mid 时，先换票补出 cookie_token，避免直接
        # 落到 App 会话分支。
        if not current_cookie_token() and stoken and mid:
            await refresh_cookie_token()
        if current_cookie_token():
            headers["DS"] = _generate_ds()
            web_response = await client.get(
                ROLES_URL, headers=headers, cookies=cookies, timeout=timeout
            )
            web_code = _role_response_retcode(web_response)
            if web_code == 0:
                return web_response
            if web_code == -100:
                # cookie_token 存在但已过期时，先换票刷新再重试网页接口；
                # 这一步不能省，否则会带着过期凭据直接退到必败的 App 会话。
                if await refresh_cookie_token():
                    headers["DS"] = _generate_ds()
                    web_response = await client.get(
                        ROLES_URL, headers=headers, cookies=cookies, timeout=timeout
                    )
                    web_code = _role_response_retcode(web_response)
                    if web_code == 0:
                        return web_response
            if not (stoken and mid):
                return web_response
            logger.debug("网页角色接口未返回成功，改用 App 会话兜底")

    if uid and stoken and mid:
        headers.pop("Origin", None)
        headers.pop("X-Requested-With", None)
        headers.update(
            {
                "x-rpc-client_type": "2",
                "x-rpc-app_id": "ddxf5qt290cg",
                "Referer": "https://app.mihoyo.com/",
                "DS": _generate_ds(app=True),
            }
        )
        response = await client.get(
            APP_ROLES_URL,
            headers=headers,
            cookies={"stuid": uid, "stoken": stoken, "mid": mid},
            timeout=timeout,
        )
        if web_response is not None and web_code is not None:
            # 保留网页侧错误码，调用方才能区分「登录失效」和「网页接口
            # 另有问题被 App 兜底掩盖」，而不是只看到最后一次 retcode。
            response.extensions["miyoushe_web_retcode"] = web_code
        return response

    if web_response is not None:
        return web_response

    headers["DS"] = _generate_ds()
    return await client.get(
        ROLES_URL, headers=headers, cookies=cookies, timeout=timeout
    )


async def _get_game_roles(
    cookie: str,
    *,
    proxy: str | None = None,
    device_id: str = "",
    on_cookie_update: Callable[[str], Awaitable[None]] | None = None,
) -> list[dict[str, object]]:
    """获取游戏角色列表

    兼容两种 API 返回结构：
    - 扁平结构: data.list 直接是角色数组
    - 嵌套结构: data.list[].list[] 是角色数组（按游戏分组）

    on_cookie_update 用于角色接口换票刷新后回写新 Cookie。
    """
    session = prepare_miyoushe_session(cookie)
    resolved_proxy = proxy if proxy is not None else network.proxy
    async with network.client(proxy=resolved_proxy, trust_env=False) as client:
        response = await fetch_miyoushe_role_response(
            client,
            session.cookies,
            device_id=device_id or session.device_id,
            timeout=30.0,
            proxy=proxy,
            on_cookie_update=on_cookie_update,
        )
        rsp = _safe_json_parse(response)

    code = _coerce_retcode(rsp.get("retcode"))
    if code != 0:
        web_code = response.extensions.get("miyoushe_web_retcode")
        if web_code is not None and web_code != code:
            raise ValueError(
                f"米游社角色列表返回业务失败（网页业务码 {web_code}，App 业务码 {code}）"
            )
        raise ValueError(f"米游社角色列表返回业务失败（业务码 {code}）")

    # data 可能为 null（无绑定角色），list 里也可能混入非对象元素；逐层收窄再取字段。
    data = rsp.get("data")
    data_list = data.get("list") if isinstance(data, dict) else None
    roles: list[dict[str, object]] = []

    if not isinstance(data_list, list) or not data_list:
        return roles

    # 判断数据结构：首项自带 "list" 子键 = 嵌套，否则 = 扁平
    first = data_list[0]
    if isinstance(first, dict) and isinstance(first.get("list"), list):
        # 嵌套结构: data.list[].list[]
        for item in data_list:
            if not isinstance(item, dict):
                continue
            nested = item.get("list")
            if not isinstance(nested, list):
                continue
            for role in nested:
                if isinstance(role, dict) and role.get("game_biz") in GAME_CONFIG:
                    roles.append(role)
    else:
        # 扁平结构: data.list[]
        for role in data_list:
            if isinstance(role, dict) and role.get("game_biz") in GAME_CONFIG:
                roles.append(role)

    return roles


def _parse_miyoushe_sign_day(value: object) -> int:
    """把签到信息中的连续签到天数转成非负整数，无法解析时返回 0。"""

    try:
        parsed = int(value or 0)
    except (TypeError, ValueError):
        return 0
    return parsed if parsed > 0 else 0


async def _fetch_miyoushe_sign_info(
    cookie: str,
    game_cfg: dict[str, object],
    region: str,
    uid: str,
    *,
    proxy: str | None = None,
    device_id: str = "",
) -> dict[str, object] | None:
    """获取米游社签到信息；业务失败返回 None，网络异常仍上抛。"""

    headers = BASE_HEADERS.copy()
    query = f"lang=zh-cn&act_id={game_cfg['act_id']}&region={region}&uid={uid}"
    headers["DS"] = _generate_ds()
    headers["x-rpc-device_id"] = device_id or _generate_device_id(cookie)
    headers.update(game_cfg.get("extra_headers", {}))

    url = f"{game_cfg.get('info_url', INFO_URL)}?{query}"

    resolved_proxy = proxy if proxy is not None else network.proxy
    async with network.client(proxy=resolved_proxy, trust_env=False) as client:
        response = await client.get(
            url,
            headers=headers,
            cookies=_parse_cookie(cookie),
            timeout=30.0,
        )
        rsp = _safe_json_parse(response)

    if _coerce_retcode(rsp.get("retcode")) != 0:
        logger.warning(f"{game_cfg['name']} 签到状态查询未完成 retcode={rsp.get('retcode')}")
        return None

    sign_info = rsp.get("data")
    if not isinstance(sign_info, dict):
        return None
    return sign_info


async def _fetch_miyoushe_sign_reward(
    cookie: str,
    game_cfg: dict[str, object],
    sign_day: int,
    *,
    proxy: str | None = None,
    device_id: str = "",
) -> str:
    """按连续签到天数从 home 奖励列表解析今日奖励。"""

    if sign_day < 1:
        return ""

    query = f"lang=zh-cn&act_id={game_cfg['act_id']}"
    headers = BASE_HEADERS.copy()
    headers["DS"] = _generate_ds()
    headers["x-rpc-device_id"] = device_id or _generate_device_id(cookie)
    headers.update(game_cfg.get("extra_headers", {}))

    url = f"{game_cfg.get('home_url', HOME_URL)}?{query}"

    try:
        resolved_proxy = proxy if proxy is not None else network.proxy
        async with network.client(proxy=resolved_proxy, trust_env=False) as client:
            response = await client.get(
                url,
                headers=headers,
                cookies=_parse_cookie(cookie),
                timeout=30.0,
            )
            rsp = _safe_json_parse(response)
    except Exception as e:
        logger.debug(f"获取{game_cfg['name']}签到奖励失败: {e}")
        return ""

    if _coerce_retcode(rsp.get("retcode")) != 0:
        return ""

    data = rsp.get("data")
    if not isinstance(data, dict):
        return ""

    awards = data.get("awards") or []
    if not isinstance(awards, list) or sign_day > len(awards):
        return ""

    award = awards[sign_day - 1]
    if not isinstance(award, dict):
        return ""

    name = award.get("name") or ""
    count = award.get("cnt", 1)
    if not name:
        return ""
    return f"{name}x{count}"


async def _do_sign(
    cookie: str,
    game_cfg: dict[str, object],
    region: str,
    uid: str,
    account: str = "",
    *,
    proxy: str | None = None,
    device_id: str = "",
    game_biz: str = "",
    verification: dict[str, str] | None = None,
) -> tuple[dict[str, object], str]:
    """执行签到（含验证码重试）

    当签到返回极验（Geetest）验证码时，返回短期挑战供人工验证后重试。
    凭据恢复与无挑战的高频风控仍有有界重试，避免反复请求上游。

    Args:
        cookie: cookie 字符串
        game_cfg: 游戏配置
        region: 服务器区号
        uid: 游戏 UID
        account: 账号标识（如 nickname/nickname(uid)），为空时用 stuid 构造
        game_biz: 游戏的 game_biz（如 hk4e_cn），用于回填验证挑战；缺省按 game_cfg 反查

    Returns:
        (签到结果, 实际生效的 cookie 字符串) 元组；
        cookie_token 过期被刷新后返回新 cookie，供同一轮后续游戏复用。
    """
    cookies = _parse_cookie(cookie)
    stuid = _get_stuid(cookies)
    if not account:
        account = f"{stuid}/{stuid}({uid})" if uid else f"{stuid}/米游社"

    body = json.dumps(
        {"act_id": game_cfg["act_id"], "region": region, "uid": uid},
        separators=(",", ":"),
    )
    sign_url = game_cfg["sign_url"]
    # 换票与替代 token 各只做一次：换回来的新 token 仍被判 -100 时凭据本身
    # 已经不可救，继续在两代 token 之间来回替换只会多打上游请求、抬高风控概率。
    # v2 与 ltoken 用各自的标志：两者是不同代际的凭据，v2 试过失败不代表
    # ltoken 也过期，共用一个标志会让最后一枚可用凭据永远试不到。
    exchanged = False
    v2_substituted = False
    ltoken_substituted = False

    for attempt in range(CAPTCHA_MAX_RETRIES + 1):
        headers = BASE_HEADERS.copy()
        headers["DS"] = _generate_ds()
        headers["x-rpc-device_id"] = device_id or _generate_device_id(cookie)
        headers.update(game_cfg.get("extra_headers", {}))
        if verification:
            for key in ("challenge", "validate", "seccode"):
                headers[f"x-rpc-{key}"] = verification[f"geetest_{key}"]

        resolved_proxy = proxy if proxy is not None else network.proxy
        async with network.client(proxy=resolved_proxy, trust_env=False) as client:
            response = await client.post(
                sign_url,
                headers=headers,
                content=body,
                cookies=cookies,
                timeout=30.0,
            )
            rsp = _safe_json_parse(response)

        retcode_raw = rsp.get("retcode")
        # 上游同一个业务码会出现 int / 字符串两种形态，统一归一后再做分支判断。
        retcode = _coerce_retcode(retcode_raw)
        data = rsp.get("data")
        if not isinstance(data, dict):
            data = {}
        logger.info(f"{game_cfg['name']} 签到响应 retcode={retcode_raw} 尝试={attempt + 1}")

        # ---- 需要验证码（极验风控） ----
        # 部分游戏 retcode=0 仍会携带挑战；必须先判断，不能误报签到成功。
        if data.get("gt") and data.get("challenge"):
            logger.warning(f"{game_cfg['name']} 签到需要人工验证 retcode={retcode}")
            return _SignOutcome(
                {
                    "account": account, "game": game_cfg["name"], "platform": "米游社",
                    "status": "风控", "reward": "", "reason": "请完成人工验证后继续签到",
                    "_verification": {
                        "kind": "game", "gt": str(data["gt"]), "challenge": str(data["challenge"]),
                        "gameBiz": game_biz
                        or next(
                            (
                                key
                                for key, value in GAME_CONFIG.items()
                                if value is game_cfg or value == game_cfg
                            ),
                            "",
                        ),
                        "region": region, "uid": uid,
                    },
                }, cookie,
            )

        # ---- 成功 ----
        if retcode == 0:
            reward = ""
            award = data.get("award", {})
            if award:
                reward = f"{award.get('name', '')}x{award.get('cnt', 1)}"
            logger.info(f"{account} {game_cfg['name']} 签到成功")
            return _SignOutcome(
                {
                    "account": account,
                    "game": game_cfg["name"],
                    "platform": "米游社",
                    "status": "成功",
                    "reward": reward,
                    "reason": "",
                },
                cookie,
            )

        # ---- 已签到 ----
        # message 可能是 null（上游漏字段），先归一成字符串再判断，否则会抛 TypeError.
        response_message = rsp.get("message")
        if not isinstance(response_message, str):
            response_message = ""
        if retcode == -5003 or "请勿重复签到" in response_message:
            return _SignOutcome(
                {
                    "account": account,
                    "game": game_cfg["name"],
                    "platform": "米游社",
                    "status": "已签到",
                    "reward": "",
                    "reason": "",
                },
                cookie,
            )

        # ---- -100: cookie_token 过期，尝试多种方式恢复 ----
        if retcode == -100:
            parsed = _parse_cookie(cookie)
            # 新版凭据只有 stoken_v2 / mid_v2，先把兼容别名补齐再判断，
            # 否则会误判成「没有 stoken」，整条签到直接失败。
            _ensure_auth_aliases(parsed)
            has_stoken = bool(parsed.get("stoken"))
            has_mid = bool(parsed.get("mid"))

            refreshed = False

            # 方式 1: 用 stoken 换票刷新 cookie_token（含 cookie_token_v2）
            if (
                has_stoken
                and has_mid
                and not exchanged
                and attempt < CAPTCHA_MAX_RETRIES
            ):
                stuid = _get_stuid(parsed)
                logger.warning(
                    f"{account} {game_cfg['name']} cookie_token 过期，"
                    f"尝试用 stoken 换票刷新"
                )
                try:
                    tokens = await derive_miyoushe_tokens(
                        parsed["stoken"],
                        parsed["mid"],
                        stuid,
                        proxy=proxy,
                    )
                    apply_miyoushe_token_updates(parsed, tokens)
                    if tokens.get("uid"):
                        _ensure_uid_aliases(parsed, tokens["uid"])
                    cookie = _build_cookie_str(parsed)
                    refreshed = True
                    exchanged = True
                except Exception as e:
                    _log_miyoushe_exception("stoken 换票失败", e)

            # 方式 2: 用 cookie_token_v2 替换 cookie_token
            # 只有两代 token 取值不同才值得替换：凭据只带 cookie_token_v2 时，
            # 别名补齐已经把 cookie_token 填成同一个值，再「替换」等于原样重发，
            # 会白白多打几轮签到请求并消耗风控额度。
            v2_token = str(parsed.get("cookie_token_v2") or "")
            if (
                not refreshed
                and not v2_substituted
                and v2_token
                and v2_token != parsed.get("cookie_token")
                and attempt < CAPTCHA_MAX_RETRIES
            ):
                logger.info(f"{account} {game_cfg['name']} 尝试用 cookie_token_v2 替代")
                parsed["cookie_token"] = v2_token
                cookie = _build_cookie_str(parsed)
                refreshed = True
                v2_substituted = True

            # 方式 3: 用 ltoken 替换 cookie_token（同样要求取值不同）
            ltoken = str(parsed.get("ltoken") or "")
            if (
                not refreshed
                and not ltoken_substituted
                and ltoken
                and ltoken != parsed.get("cookie_token")
                and attempt < CAPTCHA_MAX_RETRIES
            ):
                logger.info(f"{account} {game_cfg['name']} 尝试用 ltoken 替代")
                parsed["cookie_token"] = ltoken
                cookie = _build_cookie_str(parsed)
                refreshed = True
                ltoken_substituted = True

            if refreshed:
                cookies = parsed.copy()
                await asyncio.sleep(random.uniform(1.0, 3.0))
                continue

            return _SignOutcome(
                {
                    "account": account,
                    "game": game_cfg["name"],
                    "platform": "米游社",
                    "status": "失败",
                    "reward": "",
                    "reason": "请登录后重试（cookie_token 过期，无可用替代 token）",
                },
                cookie,
            )

        # ---- retcode 1034：高频风控 ----
        if retcode == 1034:
            if attempt < CAPTCHA_MAX_RETRIES:
                delay = random.uniform(*CAPTCHA_RETRY_DELAY)
                logger.warning(
                    f"{account} {game_cfg['name']} 高频风控 (retcode=1034) "
                    f"(第 {attempt + 1}/{CAPTCHA_MAX_RETRIES} 次)，"
                    f"等待 {delay:.0f} 秒后重试"
                )
                await asyncio.sleep(delay)
                continue
            else:
                return _SignOutcome(
                    {
                        "account": account,
                        "game": game_cfg["name"],
                        "platform": "米游社",
                        "status": "风控",
                        "reward": "",
                        "reason": "高频风控 (retcode=1034)，重试次数耗尽",
                    },
                    cookie,
                )

        # ---- 其他失败 ----
        message = f"{rsp.get('message') or '未知错误'}（retcode={retcode_raw}）"
        logger.warning(f"{account} {game_cfg['name']} 签到失败: {message}")
        return _SignOutcome(
            {
                "account": account,
                "game": game_cfg["name"],
                "platform": "米游社",
                "status": "失败",
                "reward": "",
                "reason": message,
            },
            cookie,
        )

    # 理论上不会到这里
    return _SignOutcome(
        {
            "account": account,
            "game": game_cfg["name"],
            "platform": "米游社",
            "status": "失败",
            "reward": "",
            "reason": "签到流程异常退出",
        },
        cookie,
    )
