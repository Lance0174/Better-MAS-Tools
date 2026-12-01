"""手机前台运行入口；复用现有 API 和签到编排，不启动本机监听端口。"""

import asyncio
import json
import time
from datetime import datetime
from urllib.parse import urlsplit

import httpx

from app.core.runtime import runtime
from app.core.state import state
from app.models.config import SavedState
from app.services.android import (
    AndroidStorage,
    AndroidTransport,
    AndroidWikiStorage,
    NativeCall,
)
from app.services.endfield_wiki import WikiStore
from app.services.network import network
from app.tools.community_contract import CommunitySignInProgressError
from app.tools.community_sign_provider import has_community_credentials
from app.utils.constants import UTC8
from app.utils.logger import get_logger

logger = get_logger("手机本地服务")


class AndroidRuntime:
    def __init__(self, call: NativeCall, *, embedded: bool = False):
        self.call = call
        self.embedded = embedded
        self.resident = False
        self.client: httpx.AsyncClient | None = None
        self.startup_task: asyncio.Task | None = None
        self.requests: dict[str, asyncio.Task] = {}
        self.startup_running = False
        self.wiki_store: WikiStore | None = None
        self.wiki_lock = asyncio.Lock()
        self.wiki_ready = False

    async def initialize(self, *, run_startup: bool) -> None:
        started = time.perf_counter()
        storage = AndroidStorage(self.call)
        state.data = await storage.load()
        state.storage = storage
        settings = state.data.settings
        if settings.CloudMode or settings.RelayEnabled or settings.Proxy or settings.LightMode:
            # 清理旧安装中的桌面开关。账号和记录与本机设置在同一事务中保留。
            def disable_desktop_settings(candidate: SavedState) -> None:
                candidate.settings.CloudMode = False
                candidate.settings.RelayEnabled = False
                candidate.settings.Proxy = ""
                candidate.settings.LightMode = False

            await state.mutate(disable_desktop_settings)
        network.transport_factory = lambda: AndroidTransport(self.call)
        network.local_connections = False
        network.proxy = None
        from app.main import create_app

        logger.info(
            f"本机配置读取耗时 {round((time.perf_counter() - started) * 1000)} ms，"
            f"账号数={len(state.accounts)}"
        )
        build_started = time.perf_counter()
        self.wiki_store = WikiStore(storage=AndroidWikiStorage(self.call))
        app = create_app(
            start_scheduler=False,
            external_state=True,
            wiki_store=self.wiki_store,
            mas_enabled=False,
        )
        logger.info(
            f"后端应用构建耗时 {round((time.perf_counter() - build_started) * 1000)} ms"
        )
        self.client = httpx.AsyncClient(
            transport=httpx.ASGITransport(app=app),
            base_url="http://localhost",
            headers={"X-Community-Session": app.state.session_key} if self.embedded else None,
        )
        logger.info(f"本地服务启动，账号数={len(state.accounts)}")
        if run_startup:
            self.startup_task = asyncio.create_task(self.sign_on_open())

    async def prepare_wiki(self) -> None:
        if self.wiki_store is None or self.wiki_ready:
            return
        async with self.wiki_lock:
            if not self.wiki_ready:
                await self.wiki_store.initialize()
                self.wiki_ready = True

    async def sign_on_open(self) -> None:
        now = datetime.now(tz=UTC8)
        today = now.strftime("%Y-%m-%d")
        settings = state.data.settings
        scheduled = (
            self.embedded and settings.ScheduledRun
            and now.strftime("%H:%M") >= settings.ScheduledTime
        )
        if self.startup_running or not (
            settings.Enabled
            and (settings.RunOnStartup or scheduled)
            and not runtime.sign_running
            and not runtime.activity_running
            and any(
                has_community_credentials(account)
                and account.get("GameSignAccount", "Enabled")
                for account in state.accounts.values()
            )
            and state.data.lastScheduledDate != today
        ):
            return
        self.startup_running = True
        try:
            # 先持久化尝试日期；闪退或反复打开 App 不自动重复访问上游。
            await state.mutate(
                lambda candidate: setattr(candidate, "lastScheduledDate", today)
            )
            await runtime.sign(force=False)
        except asyncio.CancelledError:
            raise
        except CommunitySignInProgressError:
            logger.info("已有社区任务运行，本次打开应用不重复签到")
        except Exception:
            logger.exception("打开应用时签到未完成，可在签到页查看结果并手动重试")
        finally:
            self.startup_running = False

    async def resident_loop(self) -> None:
        """后台常驻时到点补签：进程被前台服务保活，不必等用户重新打开 App。"""
        while True:
            await asyncio.sleep(60)
            if not self.resident or self.startup_running:
                continue
            if runtime.sign_running or runtime.activity_running:
                continue
            now = datetime.now(tz=UTC8)
            settings = state.data.settings
            if not (
                settings.Enabled
                and settings.ScheduledRun
                and now.strftime("%H:%M") >= settings.ScheduledTime
            ):
                continue
            if state.data.lastScheduledDate == now.strftime("%Y-%m-%d"):
                continue
            if not any(
                has_community_credentials(account)
                and account.get("GameSignAccount", "Enabled")
                for account in state.accounts.values()
            ):
                continue
            # 复用打开应用时的签到入口：日期先落盘，闪退或重复触发都不会重复访问上游。
            await self.sign_on_open()

    async def request(self, serialized: str) -> str:
        payload = json.loads(serialized)
        path = payload["path"]
        parsed = urlsplit(path)
        if parsed.scheme or parsed.netloc or not parsed.path.startswith("/api/"):
            raise ValueError("本地接口地址不受支持")
        if self.client is None:
            raise RuntimeError("本地服务尚未启动")
        request_id = payload["id"]
        current = asyncio.current_task()
        if current is not None:
            self.requests[request_id] = current
        try:
            if parsed.path.startswith("/api/wiki/"):
                await self.prepare_wiki()
            headers = dict(payload.get("headers") or {})
            body = payload.get("body") or ""
            if self.embedded and body:
                headers["Content-Type"] = "application/json"
            response = await self.client.request(
                payload["method"],
                path,
                headers=headers,
                content=body.encode("utf-8"),
            )
            return json.dumps(
                {
                    "status": response.status_code,
                    "headers": dict(response.headers),
                    "body": response.text,
                }
            )
        except Exception:
            logger.exception("手机本地接口执行失败")
            raise
        finally:
            self.requests.pop(request_id, None)

    def cancel(self, request_id: str) -> None:
        task = self.requests.get(request_id)
        if task is not None:
            task.cancel()

    async def close(self) -> None:
        pending = set(self.requests.values())
        if self.startup_task is not None:
            pending.add(self.startup_task)
        for task in pending:
            task.cancel()
        await asyncio.gather(*pending, return_exceptions=True)
        if self.client is not None:
            await self.client.aclose()
            self.client = None
