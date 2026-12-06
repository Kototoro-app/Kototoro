package org.skepsun.kototoro.core.network.webview

import android.annotation.SuppressLint
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.annotation.MainThread

private const val DEFAULT_VIEWPORT_WIDTH_PX = 1080
private const val DEFAULT_VIEWPORT_HEIGHT_PX = 1920

@MainThread
@SuppressLint("SetJavaScriptEnabled")
internal fun WebView.configureCloudflareWebViewBase(
    userAgent: String?,
    cacheMode: Int = WebSettings.LOAD_DEFAULT,
    enableDatabase: Boolean = true,
) {
    with(settings) {
        javaScriptEnabled = true
        domStorageEnabled = true
        if (enableDatabase) {
            databaseEnabled = true
        }
        useWideViewPort = true
        loadWithOverviewMode = true
        this.cacheMode = cacheMode
        if (!userAgent.isNullOrBlank()) {
            userAgentString = userAgent
        }
    }
    CookieManager.getInstance().apply {
        setAcceptCookie(true)
        setAcceptThirdPartyCookies(this@configureCloudflareWebViewBase, true)
    }
}

@MainThread
internal fun WebView.layoutOffscreenForChallenge(
    defaultWidthPx: Int = DEFAULT_VIEWPORT_WIDTH_PX,
    defaultHeightPx: Int = DEFAULT_VIEWPORT_HEIGHT_PX,
) {
    val displayMetrics = context.resources.displayMetrics
    val width = displayMetrics.widthPixels.takeIf { it > 0 } ?: defaultWidthPx
    val height = displayMetrics.heightPixels.takeIf { it > 0 } ?: defaultHeightPx
    measure(
        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
    )
    layout(0, 0, width, height)
    onResume()
    resumeTimers()
}

@MainThread
internal fun WebView.destroySafely() {
    runCatching {
        onPause()
        stopLoading()
        loadUrl("about:blank")
        destroy()
    }
}
