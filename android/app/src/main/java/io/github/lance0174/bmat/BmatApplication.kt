package io.github.lance0174.bmat

import android.app.Application
import android.os.Build
import android.os.SystemClock
import android.webkit.WebResourceResponse

open class BmatApplication : Application() {
    val engine by lazy { EmbeddedEngine(this, platformNetwork()) }
    internal val diagnostics by lazy { NativeDiagnostics(this) }
    internal var processStartedAt: Long = 0L
        private set
    internal var activityCreations: Int = 0

    override fun onCreate() {
        super.onCreate()
        processStartedAt = SystemClock.elapsedRealtime()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                diagnostics.write("未捕获异常 ${error.javaClass.name}: ${error.message.orEmpty()}（线程 ${thread.name}）")
                error.stackTrace.take(24).forEach { frame -> diagnostics.write("    位置 $frame") }
            }
            previous?.uncaughtException(thread, error)
        }
        diagnostics.write("进程启动，Android ${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}），机型 ${Build.MODEL}")
    }

    internal open fun platformNetwork(): NativeNetwork = NativeNetwork()

    internal open fun captchaResource(address: String): WebResourceResponse? = null
}
