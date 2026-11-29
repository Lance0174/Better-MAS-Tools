"""米游社换票测试的共享夹具：离线传输层与常量。

全部用 httpx.MockTransport 顶替社区网络单例，测试期间不可能发出真实请求。
放在独立模块里供多个测试文件复用，避免每个文件各抄一份 _install_transport。
"""

import httpx

from app.services.network import CommunityNetwork, network

UPSTREAM_MARKER = "FABRICATED_UPSTREAM_DETAIL"


def install_transport(monkeypatch, handler) -> None:
    """把社区网络单例换成离线 MockTransport。"""

    transport = httpx.MockTransport(handler)
    # 注入模式下 network.client 不接收 proxy，先摘掉避免触发「不支持本机代理」。
    def client(**options):
        options.pop("proxy", None)
        return CommunityNetwork.client(network, transport=transport, **options)

    monkeypatch.setattr(network, "client", client)


def fixed_response(payload: object, calls: list[httpx.Request] | None = None):
    """所有请求都返回同一个 JSON，可选记录请求以便断言。"""

    def handler(request: httpx.Request) -> httpx.Response:
        if calls is not None:
            calls.append(request)
        return httpx.Response(200, json=payload, request=request)

    return handler


async def no_sleep(_seconds: float) -> None:
    return None
