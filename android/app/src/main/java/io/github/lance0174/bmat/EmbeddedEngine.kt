package io.github.lance0174.bmat

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.Keep
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface StartupState {
    data object Preparing : StartupState
    data object Interpreter : StartupState
    data object Storage : StartupState
    data object Ready : StartupState
    data object Failed : StartupState
}

/** 原生应用进程共享一个业务引擎。所有 Python 调用均离开主线程。 */
@Keep
class EmbeddedEngine internal constructor(context: Context, private val network: NativeNetwork) {
    private val app = context.applicationContext
    private val store by lazy { LocalStateStore(app) }
    private val wiki by lazy { WikiCacheStore(app) }
    internal val diagnostics by lazy { NativeDiagnostics(app) }
    private val mutex = Mutex()
    private val workers = Executors.newFixedThreadPool(5)
    private val control = Executors.newSingleThreadExecutor()
    private var python: PyObject? = null
    private val mutableStartup = MutableStateFlow<StartupState>(StartupState.Preparing)
    private val mutableSettings = MutableStateFlow(JSONObject())
    val startup = mutableStartup.asStateFlow()
    internal val settings = mutableSettings.asStateFlow()

    suspend fun start() = mutex.withLock {
        if (mutableStartup.value is StartupState.Ready) return@withLock
        mutableStartup.value = StartupState.Interpreter
        withContext(Dispatchers.IO) {
            val started = SystemClock.elapsedRealtime()
            try {
                if (!Python.isStarted()) Python.start(AndroidPlatform(app))
                val entry = python ?: Python.getInstance().getModule("app.core.android_embedded")
                    .callAttr("EmbeddedAndroid", this@EmbeddedEngine).also { python = it }
                val settings = JSONObject(entry.callAttr("start").toString()).getJSONObject("data")
                diagnostics.write("Android engine ready in ${SystemClock.elapsedRealtime() - started} ms")
                mutableSettings.value = settings
                mutableStartup.value = StartupState.Ready
            } catch (error: Exception) {
                diagnostics.write("Android startup failed: ${error.message.orEmpty()}")
                mutableStartup.value = StartupState.Failed
            } catch (error: LinkageError) {
                diagnostics.write("Android interpreter could not load: ${error.message.orEmpty()}")
                mutableStartup.value = StartupState.Failed
            }
        }
    }

    private val preferences = Mutex()

    internal suspend fun setPreference(key: String, value: Any) = preferences.withLock {
        withContext(NonCancellable) {
            val candidate = JSONObject(settings.value.toString()).put(key, value)
            request("/api/settings", "PUT", candidate)
            mutableSettings.value = candidate
        }
    }

    fun foreground() {
        if (mutableStartup.value !is StartupState.Ready) return
        control.execute { runCatching { python?.callAttr("foreground") } }
    }

    /** 把“后台常驻”开关同步给内嵌 Python：开启后进程在后台也按定时补签。 */
    fun setResident(on: Boolean) {
        if (mutableStartup.value !is StartupState.Ready) return
        control.execute { runCatching { python?.callAttr("resident", on) } }
    }

    suspend fun request(path: String, method: String = "GET", body: JSONObject? = null): JSONObject {
        check(path.startsWith("/api/"))
        val id = UUID.randomUUID().toString()
        val request = json("id" to id, "path" to path, "method" to method, "body" to (body?.toString() ?: ""))
        val response = submit(id) { it.callAttr("request", request.toString()).toString() }
        val envelope = JSONObject(response)
        val result = JSONObject(envelope.getString("body"))
        if (envelope.getInt("status") !in 200..299 || result.optInt("code", 200) !in 200..299) {
            throw LocalRequestError(result.optString("message"))
        }
        return result
    }

    private suspend fun submit(id: String, task: (PyObject) -> String): String =
        suspendCancellableCoroutine { continuation ->
            val entry = python
            if (entry == null || mutableStartup.value !is StartupState.Ready) {
                continuation.resumeWithException(LocalRequestError(""))
                return@suspendCancellableCoroutine
            }
            val job = workers.submit {
                try {
                    val value = task(entry)
                    if (continuation.isActive) continuation.resume(value)
                } catch (error: Exception) {
                    diagnostics.write("Local request failed: ${error.message.orEmpty()}")
                    if (continuation.isActive) continuation.resumeWithException(LocalRequestError(""))
                }
            }
            continuation.invokeOnCancellation {
                job.cancel(false)
                control.execute { runCatching { entry.callAttr("cancel", id) } }
            }
        }

    @Keep
    fun call(operation: String, serialized: String): String {
        val data = JSONObject(serialized)
        val result = when (operation) {
            "engine.stage" -> {
                if (data.optString("stage") == "storage") mutableStartup.value = StartupState.Storage
                JSONObject()
            }
            "state.read" -> json("state" to (store.read() ?: JSONObject.NULL))
            "state.write" -> {
                store.write(data.getString("state"))
                json("saved" to true)
            }
            "wiki.read" -> json("content" to (wiki.read(data.getString("path")) ?: JSONObject.NULL))
            "wiki.write" -> {
                wiki.write(data.getString("path"), data.getString("content"))
                json("saved" to true)
            }
            "http.request" -> network.request(data)
            "http.cancel" -> {
                network.cancel(data.getString("id"))
                JSONObject()
            }
            "log.write" -> {
                diagnostics.write(data.getString("message"))
                JSONObject()
            }
            else -> throw IllegalArgumentException("Unsupported in-process operation")
        }
        return result.toString()
    }

    internal fun loadArtwork(address: String): ByteArray? = runCatching { network.artwork(address) }.getOrNull()
}

class LocalRequestError(val reason: String) : Exception()

internal fun json(vararg fields: Pair<String, Any?>): JSONObject = JSONObject().apply {
    fields.forEach { (name, value) -> put(name, value ?: JSONObject.NULL) }
}

internal fun JSONObject.array(name: String): List<JSONObject> = optJSONArray(name)?.objects().orEmpty()
internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)
internal fun JSONArray.strings(): List<String> = (0 until length()).map { optString(it) }

internal fun query(path: String, vararg fields: Pair<String, Any>): String =
    fields.joinToString("&", prefix = "$path?") { (name, value) -> "$name=${Uri.encode(value.toString())}" }

internal suspend fun <T> attempt(run: suspend () -> T): Result<T> = try {
    Result.success(run())
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    Result.failure(error)
}
