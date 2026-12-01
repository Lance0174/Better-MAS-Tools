"""原生 Android 进程的异步业务入口。一个引擎持有一个事件循环。"""

import asyncio
import json
from concurrent.futures import Future
from concurrent.futures import TimeoutError as ThreadTimeout
from threading import Lock, Thread

from app.core.android_runtime import AndroidRuntime
from app.utils.logger import get_logger

logger = get_logger("安卓本地引擎")


class EmbeddedAndroid:
    def __init__(self, native):
        self.native = native
        self.runtime = AndroidRuntime(self._call, embedded=True)
        self._resident = False
        self.loop = None
        self.stop = None
        self.boot: Future | None = None
        self.boot_lock = Lock()

    async def _call(self, operation: str, payload: str) -> str:
        return await asyncio.to_thread(self.native.call, operation, payload)

    def start(self) -> str:
        with self.boot_lock:
            if self.boot is not None and self.boot.done() and self.boot.exception() is not None:
                self.boot = None
                self.runtime = AndroidRuntime(self._call, embedded=True)
                self.runtime.resident = self._resident
            if self.boot is None:
                self.boot = Future()
                Thread(target=self._serve, args=(self.boot,), daemon=True).start()
            boot = self.boot
        return boot.result(timeout=45)

    def resident(self, value: bool) -> str:
        """原生设置里的“后台常驻”开关：开启后进程在后台也按定时补签。"""
        self._resident = bool(value)
        self.runtime.resident = self._resident
        return "{}"

    def _serve(self, boot: Future) -> None:
        try:
            asyncio.run(self._run(boot))
        except Exception as error:
            if not boot.done():
                boot.set_exception(error)

    async def _run(self, boot: Future) -> None:
        self.loop = asyncio.get_running_loop()
        self.stop = asyncio.Event()
        try:
            await self._call("engine.stage", '{"stage":"storage"}')
            await self.runtime.initialize(run_startup=False)
            response = await self.runtime.request(
                '{"id":"boot-settings","method":"GET","path":"/api/settings"}'
            )
            envelope = json.loads(response)
            if envelope["status"] != 200:
                raise RuntimeError("无法读取手机设置")
            boot.set_result(envelope["body"])
            # 常驻模式由原生设置控制：循环常驻，开关只切换策略，不需要重启引擎。
            asyncio.create_task(self.runtime.resident_loop())
            await self.stop.wait()
        finally:
            await self.runtime.close()

    def _submit(self, operation, *, timeout: int = 180):
        self.start()
        if self.loop is None or self.loop.is_closed():
            raise RuntimeError("本机服务已停止")
        task = asyncio.run_coroutine_threadsafe(operation(), self.loop)
        try:
            return task.result(timeout=timeout)
        except ThreadTimeout:
            task.cancel()
            raise

    def request(self, serialized: str) -> str:
        return self._submit(lambda: self.runtime.request(serialized))

    def cancel(self, request_id: str) -> None:
        if self.loop is not None and not self.loop.is_closed():
            self.loop.call_soon_threadsafe(self.runtime.cancel, request_id)

    def foreground(self) -> None:
        if self.boot is None or not self.boot.done() or self.boot.exception() is not None:
            return

        def sign() -> None:
            previous = self.runtime.startup_task
            if previous is None or previous.done():
                self.runtime.startup_task = asyncio.create_task(self.runtime.sign_on_open())

        if self.loop is not None and not self.loop.is_closed():
            self.loop.call_soon_threadsafe(sign)

    def close(self) -> None:
        if self.loop is not None and self.stop is not None and not self.loop.is_closed():
            self.loop.call_soon_threadsafe(self.stop.set)
