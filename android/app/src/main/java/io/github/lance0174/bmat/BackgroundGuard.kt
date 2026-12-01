package io.github.lance0174.bmat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings

/**
 * 安卓特供的前台服务：
 * 1. 扫码登录、手动签到这类“跑到一半必须等用户”的流程期间把进程提到前台，
 *    切去米游社客户端扫码回来时不会被系统回收，登录结果不会丢。
 * 2. 用户在设置里开启“后台常驻”后常驻前台，进程一直活着，账号和签到状态不被清理。
 *
 * 只在需要时启用，不用时立即停止，不留常驻通知（除非用户主动开启常驻）。
 */
class GuardService : Service() {
    private var resident = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        resident = intent?.getBooleanExtra(EXTRA_RESIDENT, false) ?: NativePrefs.resident(this)
        val detail = intent?.getStringExtra(EXTRA_TEXT).orEmpty()
            .ifBlank { getString(if (resident) R.string.guard_resident else R.string.guard_default) }
        val channel = ensureChannel(this)
        val notification = Notification.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(applicationInfo.loadLabel(packageManager).toString())
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return if (resident) START_STICKY else START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL_ID = "bmat-foreground"
        private const val NOTIFICATION_ID = 0x1420
        private const val EXTRA_TEXT = "text"
        private const val EXTRA_RESIDENT = "resident"

        fun ensureChannel(context: Context): String {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return CHANNEL_ID
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, context.getString(R.string.guard_channel),
                        NotificationManager.IMPORTANCE_LOW).apply {
                        description = context.getString(R.string.guard_channel_desc)
                        setShowBadge(false)
                    }
                )
            }
            return CHANNEL_ID
        }

        fun start(context: Context, text: String, resident: Boolean) {
            val intent = Intent(context, GuardService::class.java)
                .putExtra(EXTRA_TEXT, text)
                .putExtra(EXTRA_RESIDENT, resident)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, GuardService::class.java))
        }
    }
}

/** 引用计数：扫码面板和签到可能同时持有；计数归零时，常驻模式下回到常驻通知，否则停服务。 */
object BackgroundGuard {
    private var holders = 0
    private var resident = false

    private fun diagnostics(context: Context) = (context.applicationContext as? BmatApplication)?.diagnostics

    /** 开关“后台常驻”。[persist] 为 false 时只按已保存的偏好恢复，不写回。 */
    fun setResident(context: Context, on: Boolean, persist: Boolean = true) {
        resident = on
        if (persist) NativePrefs.resident(context, on)
        if (on) {
            diagnostics(context)?.write("后台常驻已开启")
            runCatching { GuardService.start(context, context.getString(R.string.guard_resident), true) }
                .onFailure { diagnostics(context)?.write("后台常驻启动失败：${it.javaClass.simpleName}") }
        } else if (holders == 0) {
            diagnostics(context)?.write("后台常驻已关闭")
            runCatching { GuardService.stop(context) }
        }
    }

    fun isResident() = resident

    fun enter(context: Context, text: String) {
        holders += 1
        diagnostics(context)?.write("后台保活开始（$text）")
        runCatching { GuardService.start(context, text, resident) }.onFailure {
            diagnostics(context)?.write("前台服务启动失败：${it.javaClass.simpleName}")
        }
    }

    fun leave(context: Context) {
        holders = (holders - 1).coerceAtLeast(0)
        if (holders > 0) return
        if (resident) {
            runCatching { GuardService.start(context, context.getString(R.string.guard_resident), true) }
        } else {
            diagnostics(context)?.write("后台保活结束")
            runCatching { GuardService.stop(context) }
        }
    }

    fun channel(context: Context) {
        runCatching { GuardService.ensureChannel(context) }
    }
}

/** 只在安卓本地生效的偏好，不经过后端设置，避免无谓的契约变更。 */
internal object NativePrefs {
    private const val STORE = "bmat-native"
    private const val RESIDENT = "resident"

    private fun store(context: Context) = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    fun resident(context: Context): Boolean = store(context).getBoolean(RESIDENT, false)

    fun resident(context: Context, value: Boolean) {
        store(context).edit().putBoolean(RESIDENT, value).apply()
    }
}

internal fun batteryOptimizationIgnored(context: Context): Boolean {
    val power = context.getSystemService(PowerManager::class.java) ?: return true
    return runCatching { power.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(true)
}

internal fun requestBatteryExemption(context: Context): Boolean = runCatching {
    context.startActivity(
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}.isSuccess

/**
 * 未完成的扫码会话。进程真的被系统杀掉后，重新打开扫码面板能接着轮询同一张二维码，
 * 不用再扫一次。
 */
internal object LoginTicket {
    private const val STORE = "login-ticket"
    private const val FRESH_MS = 240_000L

    class Saved(val ticket: String, val device: String, val qrUrl: String)

    private fun store(context: Context) = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    fun save(context: Context, route: String, ticket: String, device: String, qrUrl: String) {
        store(context).edit()
            .putString("route", route)
            .putString("ticket", ticket)
            .putString("device", device)
            .putString("qr_url", qrUrl)
            .putLong("saved_at", System.currentTimeMillis())
            .apply()
    }

    fun load(context: Context, route: String): Saved? {
        val store = store(context)
        if (store.getString("route", "") != route) return null
        val ticket = store.getString("ticket", "").orEmpty()
        val device = store.getString("device", "").orEmpty()
        val qrUrl = store.getString("qr_url", "").orEmpty()
        if (ticket.isBlank() || device.isBlank() || qrUrl.isBlank()) return null
        if (System.currentTimeMillis() - store.getLong("saved_at", 0L) > FRESH_MS) {
            clear(context)
            return null
        }
        return Saved(ticket, device, qrUrl)
    }

    fun clear(context: Context) {
        store(context).edit().clear().apply()
    }
}
