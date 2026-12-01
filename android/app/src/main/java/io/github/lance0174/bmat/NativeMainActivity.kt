package io.github.lance0174.bmat

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets

class NativeMainActivity : ComponentActivity() {
    private val engine by lazy { (application as BmatApplication).engine }
    internal lateinit var updater: UpdateInstaller
        private set
    private var imported: ((Result<String>?) -> Unit)? = null
    private var saving: String? = null

    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val callback = imported
        imported = null
        if (callback != null) {
            if (uri == null) callback(null) else readFile(uri, callback)
        }
    }
    private val saveFile = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = saving
        saving = null
        val uri = result.data?.data
        if (result.resultCode == RESULT_OK && data != null && uri != null) {
            lifecycleScope.launch {
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        requireNotNull(contentResolver.openOutputStream(uri, "wt")).use {
                            it.write(data.toByteArray(StandardCharsets.UTF_8))
                        }
                    }.isSuccess
                }
                Toast.makeText(this@NativeMainActivity, if (saved) R.string.file_exported else R.string.operation_error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val process = application as BmatApplication
        process.activityCreations += 1
        val uptime = (SystemClock.elapsedRealtime() - process.processStartedAt) / 1000
        process.diagnostics.write(
            "界面创建第 ${process.activityCreations} 次，保存状态=${if (savedInstanceState != null) "有" else "无"}，进程已运行 ${uptime}s"
        )
        updater = UpdateInstaller(this)
        setContent { NativeApp(this, engine) }
    }

    override fun onDestroy() {
        updater.close()
        super.onDestroy()
    }

    internal fun importJson(complete: (Result<String>?) -> Unit) {
        if (imported != null) {
            complete(Result.failure(IllegalStateException()))
            return
        }
        imported = complete
        try {
            openFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
        } catch (error: android.content.ActivityNotFoundException) {
            imported = null
            complete(Result.failure(error))
        }
    }

    private fun readFile(uri: Uri, complete: (Result<String>) -> Unit) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    requireNotNull(contentResolver.openInputStream(uri)).use { input ->
                        val buffer = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(65536)
                        var count = input.read(chunk)
                        while (count >= 0) {
                            require(buffer.size() + count <= 16_000_000)
                            buffer.write(chunk, 0, count)
                            count = input.read(chunk)
                        }
                        buffer.toString(StandardCharsets.UTF_8.name())
                    }
                }
            }
            complete(result)
        }
    }

    internal fun export(name: String, content: String) {
        if (saving != null || content.length > 16_000_000) return
        saving = content
        val fileName = NativePolicy.fileName(name)
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(if (fileName.endsWith(".json")) "application/json" else "text/plain")
            .putExtra(Intent.EXTRA_TITLE, fileName)
        try {
            saveFile.launch(intent)
        } catch (_: android.content.ActivityNotFoundException) {
            saving = null
            Toast.makeText(this, R.string.operation_error, Toast.LENGTH_SHORT).show()
        }
    }
}
