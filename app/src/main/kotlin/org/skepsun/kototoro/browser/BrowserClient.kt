package org.skepsun.kototoro.browser

import android.graphics.Bitmap
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.AnyThread
import androidx.annotation.WorkerThread
import org.skepsun.kototoro.core.network.webview.adblock.AdBlock
import java.io.ByteArrayInputStream

open class BrowserClient(
    private val callback: BrowserCallback,
    private val adBlock: AdBlock?,
    private val bypassAdBlock: Boolean = false,
) : WebViewClient() {

    @Volatile
    private var currentPageUrl: String? = null

    /**
     * https://stackoverflow.com/questions/57414530/illegalstateexception-reasonphrase-cant-be-empty-with-android-webview
     */

    override fun onPageFinished(webView: WebView, url: String) {
        currentPageUrl = url
        super.onPageFinished(webView, url)
        callback.onLoadingStateChanged(isLoading = false)
        callback.onPageFinished(webView, url)
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        if (!url.isNullOrEmpty()) {
            currentPageUrl = url
        }
        super.onPageStarted(view, url, favicon)
        callback.onLoadingStateChanged(isLoading = true)
    }

    override fun onPageCommitVisible(view: WebView, url: String) {
        currentPageUrl = url
        super.onPageCommitVisible(view, url)
        callback.onTitleChanged(view.title.orEmpty(), url)
    }

    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
        if (!url.isNullOrEmpty()) {
            currentPageUrl = url
        }
        super.doUpdateVisitedHistory(view, url, isReload)
        callback.onHistoryChanged()
    }

    @WorkerThread
    @Deprecated("Deprecated in Java")
    override fun shouldInterceptRequest(
        view: WebView?,
        url: String?
    ): WebResourceResponse? = if (
        shouldBlockRequest(
            view = view,
            hasTarget = !url.isNullOrEmpty(),
            isMainFrame = { false },
            resolveUrl = { url },
        )
    ) {
        emptyResponse()
    } else {
        super.shouldInterceptRequest(view, url)
    }

    @WorkerThread
    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?
    ): WebResourceResponse? = if (
        shouldBlockRequest(
            view = view,
            hasTarget = request != null,
            isMainFrame = { request?.isForMainFrame == true },
            resolveUrl = { request?.url?.toString() },
        )
    ) {
        emptyResponse()
    } else {
        super.shouldInterceptRequest(view, request)
    }

    @WorkerThread
    private inline fun shouldBlockRequest(
        view: WebView?,
        hasTarget: Boolean,
        isMainFrame: () -> Boolean,
        resolveUrl: () -> String?,
    ): Boolean {
        if (!hasTarget || bypassAdBlock || adBlock?.isEnabled != true) {
            return false
        }
        val url = resolveUrl()?.takeIf { it.isNotEmpty() } ?: return false
        if (isMainFrame()) {
            currentPageUrl = url
            return false
        }
        return !adBlock.shouldLoadUrl(url, getPageUrlSafe(view))
    }

    private fun emptyResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(byteArrayOf()))

    @AnyThread
    private fun getPageUrlSafe(view: WebView?): String? =
        currentPageUrl ?: if (view != null && Looper.myLooper() == Looper.getMainLooper()) {
            view.url
        } else {
            null
        }
}
