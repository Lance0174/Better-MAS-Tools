# SPDX-License-Identifier: AGPL-3.0-or-later
# Adapted from ZEROPOINTIX/5-in-1-auto-checkin (ZEROPOINTIX, 零点是个实数),
# commits bcd56d3 and 22c85ec. Protocol cross-check: pa001024/dna-builder (MIT).
"""皎皎角国服协议。客户端由调用方注入，凭据由账号层负责保存。"""

import base64
import hashlib
import json
import re
import secrets
import string
import time
from collections.abc import Awaitable, Callable, Mapping
from dataclasses import dataclass, field

import httpx
from Crypto.Cipher import PKCS1_v1_5
from Crypto.PublicKey import RSA

from app.services.network import network

BASE_URL = "https://dnabbs-api.yingxiong.com"
PLATFORM = "皎皎角"
TOKEN_FIELD = "JiaojiaojiaoToken"
GAME_ID = "268"
# 人机验证 id 与请求头 source 通道严格配对，配错时上游返回 code 248「网络异常」。
# 网页通道另有一套 id，但网页会话调用签到接口一律 403，本程序只用 App 会话，故不登记。
CAPTCHA_ID_ANDROID = "114d4e96cc4536050c7efaeb7e4f3c8c"
CAPTCHA_ID_IOS = "a9d7b33f6daf81efea5e3dcea8d92bd7"
CAPTCHA_IDS = {"android": CAPTCHA_ID_ANDROID, "ios": CAPTCHA_ID_IOS}
_ALREADY_SIGNED = ("已签到", "已经签到", "已签过", "重复签到")


class JiaojiaojiaoAuthError(ValueError):
    """上游明确拒绝当前会话。"""


class JiaojiaojiaoUnavailableError(ValueError):
    """网络或上游临时故障，签到状态可能尚未确认。"""


@dataclass(frozen=True)
class Credential:
    token: str = field(repr=False)
    device: str = field(repr=False)
    refresh_token: str = field(default="", repr=False)
    channel: str = "android"

    def serialize(self) -> str:
        return json.dumps(
            {
                "token": self.token,
                "devCode": self.device,
                "refreshToken": self.refresh_token,
                "channel": self.channel,
            },
            separators=(",", ":"),
        )


def _text(data: Mapping[str, object], *keys: str) -> str:
    for key in keys:
        value = data.get(key)
        if isinstance(value, str) and value.strip():
            return value.strip()
    return ""


def _credential(data: Mapping[str, object], device: str, channel: str) -> Credential:
    token = _text(data, "token", "accessToken")
    refresh = _text(data, "refreshToken", "refresh_token")
    if not token or not device:
        raise ValueError("皎皎角凭据缺少 token 或 devCode")
    if any(re.fullmatch(r"[!-~]{1,4096}", value) is None for value in (token, device)):
        raise ValueError("皎皎角凭据格式无效")
    if len(device) > 128 or (refresh and not re.fullmatch(r"[!-~]{1,4096}", refresh)):
        raise ValueError("皎皎角凭据格式无效")
    if channel not in {"android", "ios"}:
        raise ValueError("皎皎角签到需要 App 会话")
    return Credential(token, device, refresh, channel)


def parse_credential(raw: str) -> Credential:
    """接受 fork 的 App 凭据 JSON，保留登录时的设备与通道。"""
    try:
        data = json.loads(raw)
    except (ValueError, RecursionError):
        raise ValueError("皎皎角凭据必须为 JSON") from None
    if not isinstance(data, dict):
        raise ValueError("皎皎角凭据必须为 JSON 对象")
    return _credential(
        data, _text(data, "devCode", "dev_code"), _text(data, "channel") or "android"
    )


def _object(value: object) -> dict:
    if isinstance(value, str):
        try:
            value = json.loads(value)
        except (ValueError, RecursionError):
            return {}
    return value if isinstance(value, dict) else {}


def _swap(value: str, pairs: tuple[tuple[int, int], ...]) -> str:
    chars = list(value)
    for first, second in pairs:
        chars[first], chars[second] = chars[second], chars[first]
    return "".join(chars)


def _signed_headers(
    key: RSA.RsaKey, data: Mapping[str, str], token: str
) -> dict[str, str]:
    nonce = "".join(secrets.choice(string.digits) for _ in range(30))
    session_key = "".join(
        secrets.choice(string.ascii_letters + string.digits) for _ in range(16)
    )
    fields = {**data, "sa": nonce, "token": token}
    pairs = [f"{name}={fields[name]}" for name in sorted(fields) if fields[name]]
    checksum = hashlib.md5("&".join([*pairs, session_key]).encode()).hexdigest().upper()
    shuffled = _swap(checksum, ((1, 13), (5, 17), (7, 23)))
    encoded = "".join(
        f"@{ord(char) + ord(session_key[index % 16])}"
        for index, char in enumerate(shuffled)
    )
    encrypted = base64.b64encode(
        PKCS1_v1_5.new(key).encrypt(session_key.encode())
    ).decode("ascii")
    stamp = str(time.time_ns() // 1_000_000)
    seed = _swap(nonce, ((1, 17), (9, 20), (15, 16), (22, 27)))
    return {
        "tn": f"{encrypted},{encoded}",
        "sa": f"{seed[:8]}{stamp[:5]}{seed[8:16]}{stamp[5:10]}{seed[16:22]}{stamp[10:]}{seed[22:]}",
    }


class JiaojiaojiaoClient:
    def __init__(
        self, client: httpx.AsyncClient, device: str, channel: str = "android"
    ):
        self.client = client
        self.headers = {
            "countrycode": "CN",
            "source": channel,
            "version": "1.3.2",
            "versioncode": "12",
            "lang": "zh-Hans",
            "devCode": device,
            "User-Agent": "okhttp/3.10.0"
            if channel == "android"
            else "DoubleHelix/3 CFNetwork/3860.300.31 Darwin/25.2.0",
        }
        self.key: RSA.RsaKey | None = None

    async def _post(
        self, path: str, data: dict[str, str], headers: dict[str, str]
    ) -> tuple[int, dict]:
        try:
            response = await self.client.post(
                f"{BASE_URL}/{path}", data=data, headers=headers, follow_redirects=False
            )
        except httpx.RequestError:
            raise JiaojiaojiaoUnavailableError("皎皎角连接失败，请稍后重试") from None
        if response.is_redirect or response.status_code >= 500:
            raise JiaojiaojiaoUnavailableError("皎皎角服务暂不可用，请稍后重试")
        try:
            body = response.json()
        except (ValueError, RecursionError):
            body = None
        if not isinstance(body, dict) and response.is_success:
            raise JiaojiaojiaoUnavailableError("皎皎角响应格式异常")
        return response.status_code, body if isinstance(body, dict) else {}

    async def _get_key(self) -> RSA.RsaKey:
        if self.key is None:
            data = await self.request("config/getRsaPublicKey", {}, signed=False)
            try:
                encoded = base64.b64decode(_text(data, "key"), validate=True)
                self.key = RSA.import_key(encoded).public_key()
            except (ValueError, IndexError, TypeError):
                raise JiaojiaojiaoUnavailableError(
                    "皎皎角未返回可用的签名公钥"
                ) from None
        return self.key

    async def request(
        self,
        path: str,
        data: dict[str, str],
        *,
        token: str = "",
        signed: bool = True,
        already_ok: bool = False,
        failure: str = "皎皎角请求失败，请稍后重试",
    ) -> dict:
        headers = {**self.headers, "Content-Type": "application/x-www-form-urlencoded"}
        if token:
            headers["token"] = token
        if signed:
            headers.update(_signed_headers(await self._get_key(), data, token))
        status, body = await self._post(path, data, headers)
        reason = _text(body, "msg", "message")
        code = str(body.get("code", ""))
        if token and (
            status == 401
            or code in {"401", "1009"}
            or any(
                mark in reason
                for mark in (
                    "登录已过期",
                    "登录失效",
                    "请先登录",
                    "身份校验失败",
                    "token失效",
                )
            )
        ):
            raise JiaojiaojiaoAuthError("皎皎角会话已过期或不可用于签到，请重新绑定")
        if already_ok and any(mark in reason for mark in _ALREADY_SIGNED):
            return {"already": True}
        if status < 300 and (
            code in {"0", "200"} or (not code and body.get("success") is True)
        ):
            return _object(body.get("data"))
        if status == 429:
            raise JiaojiaojiaoUnavailableError("皎皎角请求频繁，请稍后重试")
        raise ValueError(
            f"{failure}（{code}）"
            if code.isascii() and code.isdecimal() and len(code) <= 6
            else failure
        )

    async def captcha_id(self) -> str:
        """取本通道的人机验证 id：上游下发优先，取不到才回退配对常量。"""
        data = await self.request("config/switchAll", {}, signed=False)
        captcha_id = _text(data, "captcha")
        if re.fullmatch(r"[A-Za-z0-9_-]{8,128}", captcha_id):
            return captcha_id
        return CAPTCHA_IDS.get(str(self.headers.get("source")), CAPTCHA_ID_ANDROID)

    async def send_sms(self, phone: str, verification: str) -> None:
        await self.request(
            "user/getSmsCode",
            {"mobile": phone, "vJson": verification, "isCaptcha": "1"},
            failure="皎皎角短信发送失败，请重新完成人机验证",
        )

    async def login(self, phone: str, code: str) -> Credential:
        data = await self.request(
            "user/sdkLogin",
            {"mobile": phone, "code": code, "gameList": GAME_ID, "loginType": "1"},
            failure="皎皎角登录失败，请检查短信验证码",
        )
        credential = _credential(data, self.headers["devCode"], self.headers["source"])
        await self.request("user/login/log", {}, token=credential.token, signed=False)
        return credential

    async def _refresh(self, credential: Credential) -> Credential:
        data = await self.request(
            "user/refreshToken",
            {"refreshToken": credential.refresh_token},
            token=credential.token,
            failure="皎皎角续期失败，请重新绑定",
        )
        # 该接口只保证回传新 token；参考实现（fork 的 jjjSign）同样只取 data.token，
        # 说明 refreshToken 长期有效、不轮换，因此上游没给就沿用原值继续保存。
        return _credential(
            {
                "token": _text(data, "token", "accessToken"),
                "refreshToken": _text(data, "refreshToken") or credential.refresh_token,
            },
            credential.device,
            credential.channel,
        )

    async def _sign_game(self, token: str) -> dict[str, str]:
        data = await self.request(
            "encourage/signin/show", {"gameId": GAME_ID}, token=token
        )
        if str(data.get("todaySignin", "")).lower() in {"true", "1"}:
            return {"status": "已签到"}
        awards = data.get("dayAward")
        day = str(data.get("signinTime", "0"))
        period = str(_object(data.get("period")).get("id", ""))
        if (
            not isinstance(awards, list)
            or not re.fullmatch(r"[0-9]{1,5}", day)
            or not re.fullmatch(r"[1-9][0-9]{0,23}", period)
        ):
            raise ValueError("皎皎角游戏签到日历不完整")
        award = next(
            (
                item
                for item in awards
                if isinstance(item, dict)
                and str(item.get("dayInPeriod")) == str(int(day) + 1)
            ),
            {},
        )
        award_id = str(award.get("id", ""))
        if not re.fullmatch(r"[1-9][0-9]{0,23}", award_id):
            raise ValueError("皎皎角游戏签到日历缺少今日奖励")
        result = await self.request(
            "encourage/signin/signin",
            {"dayAwardId": award_id, "periodId": period, "signinType": "1"},
            token=token,
            already_ok=True,
            failure="皎皎角游戏签到失败",
        )
        if result.get("already") is True:
            return {"status": "已签到"}
        name = _text(award, "awardName")[:80]
        count = str(award.get("awardNum", ""))
        reward = (
            f"{name}×{count}" if name and re.fullmatch(r"[0-9]{1,8}", count) else name
        )
        return {"status": "成功", "reward": reward}

    async def _sign_community(self, token: str) -> dict[str, str]:
        result = await self.request(
            "user/signIn",
            {"gameId": GAME_ID},
            token=token,
            already_ok=True,
            failure="皎皎角社区签到失败",
        )
        return {"status": "已签到" if result.get("already") is True else "成功"}

    async def sign(
        self,
        credential: Credential,
        *,
        on_refresh: Callable[[str], Awaitable[None]],
    ) -> tuple[list[dict[str, object]], Credential]:
        """仅在明确鉴权失败时续期一次，单个任务的失败不吞掉另一项结果。

        续期次数按任务各算一次：游戏签到与社区签到是两个独立入口，
        其中一个用掉续期后另一个遇到 401 仍应有机会换到新 token。
        """
        results: list[dict[str, object]] = []
        for name, action in (
            ("二重螺旋", self._sign_game),
            ("皎皎角社区", self._sign_community),
        ):
            refresh_attempted = False
            try:
                try:
                    detail = await action(credential.token)
                except JiaojiaojiaoAuthError:
                    if refresh_attempted or not credential.refresh_token:
                        raise
                    refresh_attempted = True
                    credential = await self._refresh(credential)
                    await on_refresh(credential.serialize())
                    detail = await action(credential.token)
            except ValueError as error:
                detail = {"status": "失败", "reason": str(error)}
            results.append({"game": name, "platform": PLATFORM, **detail})
        return results, credential


async def probe_jiaojiaojiao_credential(
    raw: str, *, proxy: str | None = None, timeout: float = 5.0
) -> tuple[str, str]:
    """调用登录日志接口验证皎皎角 token；不签到、不刷新 token。"""

    try:
        credential = parse_credential(raw)
    except ValueError as exc:
        return "invalid", str(exc)

    try:
        async with network.client(
            proxy=proxy, trust_env=False, timeout=timeout
        ) as client:
            session = JiaojiaojiaoClient(
                client, credential.device, credential.channel
            )
            await session.request(
                "user/login/log", {}, token=credential.token, signed=False
            )
    except JiaojiaojiaoAuthError as exc:
        return "invalid", str(exc)
    except JiaojiaojiaoUnavailableError as exc:
        return "unknown", str(exc)
    except (httpx.TimeoutException, httpx.NetworkError, httpx.ProxyError):
        return "unknown", "网络异常，暂时无法校验皎皎角凭据"
    except ValueError as exc:
        # 上游对失效 token 返回 code 220（token 解析不出用户信息）。
        if "（220）" in str(exc):
            return "invalid", "皎皎角会话已过期，请重新绑定"
        return "unknown", str(exc)
    return "valid", ""
