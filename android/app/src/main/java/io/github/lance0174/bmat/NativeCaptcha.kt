package io.github.lance0174.bmat

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.net.Uri
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import java.io.ByteArrayInputStream
import java.util.UUID
import org.json.JSONObject
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class CaptchaChallenge(
    val alicom: Boolean = false,
    val version: Int = 3,
    val captchaId: String = "",
    val gt: String = "",
    val challenge: String = "",
)

@Composable
internal fun CaptchaSheet(challenge: CaptchaChallenge, close: () -> Unit, solved: (JSONObject) -> Unit) {
    val context = LocalContext.current
    val onClose by rememberUpdatedState(close)
    val onSolved by rememberUpdatedState(solved)
    var generation by remember { mutableIntStateOf(0) }
    var failed by remember(generation) { mutableStateOf(false) }
    val dark = MiuixTheme.colorScheme.surface.luminance() < 0.45f
    if (failed) {
        CenterSheet(stringResource(R.string.login_captcha), close) {
            Hint(stringResource(R.string.login_captcha_failed))
            FlatAction(R.string.login_captcha_again, Modifier.fillMaxWidth()) { generation++ }
        }
        return
    }

    DisposableEffect(context, challenge, generation, dark) {
        // WebView 直接挂到系统窗口的 View 层级，以便正确呈现和接收拖动。
        val theme = if (dark) android.R.style.Theme_Material_Dialog_Alert
        else android.R.style.Theme_Material_Light_Dialog_Alert
        val builder = AlertDialog.Builder(context, theme)
        val frame = FrameLayout(builder.context)
        val metrics = context.resources.displayMetrics
        val height = minOf((420 * metrics.density).toInt(), metrics.heightPixels * 3 / 5)
        val spinner = ProgressBar(builder.context)
        val timeout = Runnable { failed = true }
        val web = CaptchaView(builder.context, challenge) { result ->
            when {
                result.optBoolean("closed") -> onClose()
                result.optBoolean("error") -> failed = true
                result.optBoolean("ready") -> {
                    frame.removeCallbacks(timeout)
                    frame.removeView(spinner)
                }
                else -> result.optJSONObject("solution")?.let(onSolved)
            }
        }
        frame.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        frame.addView(spinner, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ))
        val dialog = builder.setTitle(R.string.login_captcha)
            .setView(frame)
            .setNegativeButton(R.string.close) { _, _ -> onClose() }
            .setOnCancelListener { onClose() }
            .show()
        frame.postDelayed(timeout, 25_000)
        onDispose {
            frame.removeCallbacks(timeout)
            frame.removeView(web)
            web.release()
            dialog.dismiss()
        }
    }
}

private const val CAPTCHA_ORIGIN = "https://captcha.bmat.invalid"
private const val HOST_PATH = "/captcha-host.html"
private val hostAssets = setOf(HOST_PATH, "/captcha-host.js", "/captcha-host.css")
private val providerAssets = setOf("/captcha.html", "/captcha.js", "/captcha.css",
    "/assets/jiaojiaojiao-captcha.html", "/assets/jiaojiaojiao-captcha.js")

@SuppressLint("SetJavaScriptEnabled")
private class CaptchaView(context: Context, challenge: CaptchaChallenge, private val deliver: (JSONObject) -> Unit) : WebView(context) {
    private val nonce = UUID.randomUUID().toString()
    private val host = NativePolicy.ORIGIN + HOST_PATH
    private var port: WebMessagePort? = null
    private var finished = false

    init {
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.setSupportMultipleWindows(false)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.isForMainFrame) return true
                val address = request.url.toString()
                return !address.startsWith("$CAPTCHA_ORIGIN/") && !NativePolicy.isCaptchaHost(address)
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val uri = request.url
                val address = uri.toString()
                val path = uri.encodedPath.orEmpty()
                val own = address.startsWith("${NativePolicy.ORIGIN}/") && path in hostAssets
                val provider = address.startsWith("$CAPTCHA_ORIGIN/") && path in providerAssets
                if (request.method == "GET" && (own || provider) && (!request.isForMainFrame || path == HOST_PATH)) {
                    val headers = mutableMapOf("X-Content-Type-Options" to "nosniff", "Referrer-Policy" to "no-referrer")
                    if (path == HOST_PATH) headers["Content-Security-Policy"] =
                        "default-src 'none'; script-src 'self'; style-src 'self'; frame-src $CAPTCHA_ORIGIN; base-uri 'none'; frame-ancestors 'none'"
                    if (provider && path.endsWith(".html")) headers["Content-Security-Policy"] =
                        NativePolicy.contentPolicy(path.removePrefix("/")).replace("frame-ancestors 'self'", "frame-ancestors ${NativePolicy.ORIGIN}")
                    val mime = when (path.substringAfterLast('.')) { "js" -> "application/javascript"; "css" -> "text/css"; else -> "text/html" }
                    return WebResourceResponse(mime, "UTF-8", 200, "OK", headers, context.assets.open(path.removePrefix("/")))
                }
                return if (!request.isForMainFrame && NativePolicy.isHttps(address) && NativePolicy.isCaptchaHost(address))
                    (context.applicationContext as BmatApplication).captchaResource(address)
                else WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(byteArrayOf()))
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (finished || port != null || url.substringBefore('#') != host) return
                val channel = createWebMessageChannel()
                port = channel[0]
                channel[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
                    override fun onMessage(port: WebMessagePort, message: WebMessage) {
                        val data = message.data ?: return
                        if (finished || data.length > 64_000) return
                        val result = runCatching { JSONObject(data) }.getOrNull() ?: return
                        if (result.optString("nonce") != nonce || result.optString("kind") != "community-captcha") return
                        val solution = result.optJSONObject("solution")
                        if (solution != null && (solution.length() !in 1..12 || solution.keys().asSequence().any { key ->
                                val value = solution.opt(key)
                                value !is String || value.length > 8192
                            })) return
                        if (solution != null || result.optBoolean("closed") || result.optBoolean("error")) finished = true
                        deliver(result)
                    }
                })
                postWebMessage(WebMessage("bmat-captcha", arrayOf(channel[1])), Uri.parse(NativePolicy.ORIGIN))
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame && !finished) deliver(json("error" to true))
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (!finished) deliver(json("error" to true))
                return true
            }
        }
        val config = json("alicom" to challenge.alicom, "version" to challenge.version, "captchaId" to challenge.captchaId,
            "gt" to challenge.gt, "challenge" to challenge.challenge, "nonce" to nonce)
        loadUrl("$host#${Uri.encode(config.toString())}")
    }

    fun release() {
        finished = true
        port?.close()
        port = null
        stopLoading()
        webViewClient = WebViewClient()
        destroy()
    }
}
