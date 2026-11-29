"""本地→云端签到同步：打包账号 token 上传，云端执行后取回结果。

只在本机云端模式下调用。token 经 HTTPS 发送到用户配置的云端后端，
云端不持久化；本地保存的是云端返回的签到结果，不保存云端明文凭据。
"""

from urllib.parse import urlsplit

from app.services.network import network
from app.utils.logger import get_logger
from app.utils.security import sanitize_log_message

logger = get_logger("云端同步")

# 云端单次同步的执行预算；`app/api/cloud.py` 用同一常量等待执行结束。
CLOUD_SYNC_TIMEOUT_SECONDS = 180.0
# 客户端超时必须比服务端预算更宽：否则慢签到会出现"云端已执行、本地结果全丢"，
# 客户端先超时，服务端随后写出的 504 没有人接收。
CLOUD_CLIENT_TIMEOUT_SECONDS = CLOUD_SYNC_TIMEOUT_SECONDS + 30.0

# 环回地址允许 http，便于本机联调；其余地址必须 https，因为同步请求会先发
# 访问密码、再发全部账号 Token。
_LOOPBACK_HOSTS = frozenset({"127.0.0.1", "localhost", "::1"})


def validate_cloud_url(value: str) -> str:
    """校验云端后端地址：HTTPS（环回地址可用 http），无路径/查询/凭据。"""
    url = urlsplit(value)
    host = (url.hostname or "").strip("[]").lower()
    scheme_allowed = url.scheme == "https" or (
        url.scheme == "http" and host in _LOOPBACK_HOSTS
    )
    if (
        not scheme_allowed
        or not host
        or url.username
        or url.password
        or url.query
        or url.fragment
        or url.path not in {"", "/"}
    ):
        raise ValueError(
            "云端地址必须是 HTTPS 根地址，不含路径或参数（本机环回地址可用 http）"
        )
    return value.rstrip("/")


async def sync_sign(
    *,
    base_url: str,
    password: str,
    accounts: list[dict[str, object]],
    miyoushe_bbs: bool,
) -> list[dict[str, object]]:
    """把账号 token 上传云端执行签到，返回结果列表。

    Args:
        base_url: 云端后端地址（用户配置）。
        password: 云端访问密码；先换取会话再执行，避免明文密码进请求体。
        accounts: 本地账号 [{uid, name, enabled, tokens}]。
        miyoushe_bbs: 是否执行米游币任务。

    Returns:
        云端返回的签到结果列表（status/reward/reason/signedAt 等）。
    """
    base = validate_cloud_url(base_url)
    if not password:
        raise ValueError("请先在设置中填写云端访问密码")

    async with network.client(
        proxy=None,
        trust_env=False,
        timeout=CLOUD_CLIENT_TIMEOUT_SECONDS,
        follow_redirects=False,
    ) as client:
        # 先用密码换会话密钥（与远端登录一致）；程序调用不带 Origin，避免被云端来源校验拒绝。
        session_resp = await client.post(
            base + "/api/session",
            json={"password": password},
        )
        # 不走 raise_for_status：httpx.HTTPStatusError 不是 ValueError，
        # 会被全局兜底当成未知异常，用户只看到「操作未完成」而看不到密码错误。
        if session_resp.status_code == 401:
            raise ValueError("云端访问密码不正确，请检查后重试")
        if session_resp.status_code >= 400:
            raise ValueError("云端登录失败，请检查云端地址与访问密码")
        try:
            session = session_resp.json()
        except ValueError:
            raise ValueError("云端返回内容无法解析，请检查云端地址") from None
        if not isinstance(session, dict) or not session.get("key"):
            raise ValueError("云端登录失败，请检查访问密码与地址")
        headers = {"x-community-session": str(session["key"])}

        # 上传账号并执行签到。
        resp = await client.post(
            base + "/api/cloud/sync",
            json={
                "accounts": [
                    {
                        "uid": item["uid"],
                        "name": item.get("name", ""),
                        "enabled": item.get("enabled", True),
                        "tokens": item.get("tokens", {}),
                    }
                    for item in accounts
                ],
                "miyoushe_bbs": miyoushe_bbs,
            },
            headers=headers,
        )
        if resp.status_code >= 400:
            raise ValueError("云端签到未完成，请检查云端服务状态")
        try:
            data = resp.json()
        except ValueError:
            raise ValueError("云端返回内容无法解析，请检查云端地址") from None
        if not isinstance(data, dict) or data.get("code") not in (200, None):
            message = data.get("message", "云端签到未完成") if isinstance(data, dict) else "云端响应无效"
            # 远端文案属于外部数据，与转发层一样先脱敏再回给客户端。
            raise ValueError(sanitize_log_message(str(message)))
        results = data.get("data") or []
        if not isinstance(results, list):
            raise ValueError("云端返回结果格式无效")
        return [dict(item) for item in results if isinstance(item, dict)]
