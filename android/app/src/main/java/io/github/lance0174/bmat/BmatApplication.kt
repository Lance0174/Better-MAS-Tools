package io.github.lance0174.bmat

import android.app.Application
import android.webkit.WebResourceResponse

open class BmatApplication : Application() {
    val engine by lazy { EmbeddedEngine(this, platformNetwork()) }

    internal open fun platformNetwork(): NativeNetwork = NativeNetwork()

    internal open fun captchaResource(address: String): WebResourceResponse? = null
}
