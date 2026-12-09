package org.skepsun.kototoro.browser

import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import org.skepsun.kototoro.core.model.ContentSource
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.network.CommonHeaders
import org.skepsun.kototoro.core.network.proxy.ProxyProvider
import org.skepsun.kototoro.core.network.webview.adblock.AdBlock
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.parser.ParserContentRepository
import org.skepsun.kototoro.core.ui.BaseComposeActivity
import org.skepsun.kototoro.core.ui.progress.LinearProgressIndicator
import org.skepsun.kototoro.core.util.ext.configureForParser
import org.skepsun.kototoro.core.util.ext.makeSnackbar
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.util.nullIfEmpty

@AndroidEntryPoint
abstract class BaseBrowserActivity : BaseComposeActivity(), BrowserCallback {

    @Inject
    lateinit var proxyProvider: ProxyProvider

    @Inject
    lateinit var mangaRepositoryFactory: ContentRepository.Factory

    @Inject
    lateinit var adBlock: AdBlock

    /**
     * A message about the page. The WebView lives inside Compose and is not attached during onCreate, where a
     * Snackbar finds no parent and throws (issue #710), so until then the message is a toast.
     */
    protected fun showBrowserMessage(message: CharSequence, long: Boolean = true) {
        if (isFinishing || isDestroyed) return
        if (browserWebView.isAttachedToWindow) {
            browserWebView.makeSnackbar(message, if (long) Snackbar.LENGTH_LONG else Snackbar.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
        }
    }

    private var fileChooserCallback: android.webkit.ValueCallback<Array<android.net.Uri>>? = null

    private val fileChooserLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        // The callback must always be answered, otherwise the page's file input stays dead until the WebView is recreated.
        val uris = android.webkit.WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        fileChooserCallback?.onReceiveValue(uris)
        fileChooserCallback = null
    }

    private val browserChromeClient = object : android.webkit.WebChromeClient() {
        override fun onShowFileChooser(
            webView: WebView,
            filePathCallback: android.webkit.ValueCallback<Array<android.net.Uri>>,
            fileChooserParams: FileChooserParams,
        ): Boolean {
            fileChooserCallback?.onReceiveValue(null)
            fileChooserCallback = filePathCallback
            return try {
                fileChooserLauncher.launch(fileChooserParams.createIntent())
                true
            } catch (e: android.content.ActivityNotFoundException) {
                fileChooserCallback = null
                filePathCallback.onReceiveValue(null)
                showBrowserMessage(getString(org.skepsun.kototoro.R.string.operation_not_supported), long = false)
                true
            }
        }
    }

    private lateinit var onBackPressedCallback: WebViewBackPressedCallback
    protected lateinit var browserWebView: WebView

    private var isBrowserLoading by mutableStateOf(false)
    private var shouldShowBrowserToolbar by mutableStateOf(true)
    private var webViewContentAlpha by mutableFloatStateOf(1f)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            browserWebView = WebView(this)
        } catch (e: Exception) {
            if (e is android.util.AndroidException || e.cause is android.util.AndroidException) {
                android.widget.Toast.makeText(this, org.skepsun.kototoro.R.string.web_view_unavailable, android.widget.Toast.LENGTH_LONG).show()
                finishAfterTransition()
                return
            }
            throw e
        }
        // AndroidView would otherwise attach it as WRAP_CONTENT, which makes Chromium resolve CSS vh units to 0
        // and collapses site modals behind their dimming overlay (issue #869).
        browserWebView.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        setComposeContent {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.statusBars),
            ) {
                if (shouldShowBrowserToolbar) {
                    AndroidView(
                        factory = { browserToolbar },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp),
                    )
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    AndroidView(
                        factory = { browserWebView },
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (isBrowserLoading) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
        setSupportActionBar(browserToolbar)
        browserWebView.alpha = webViewContentAlpha
        browserWebView.webViewClient = android.webkit.WebViewClient()
        browserWebView.webChromeClient = browserChromeClient
        onBackPressedCallback = WebViewBackPressedCallback(browserWebView)
        onBackPressedDispatcher.addCallback(onBackPressedCallback)

        val mangaSource = ContentSource(intent?.getStringExtra(AppRouter.KEY_SOURCE))
        val repository = mangaRepositoryFactory.create(mangaSource) as? ParserContentRepository
        val userAgent = intent?.getStringExtra(AppRouter.KEY_USER_AGENT)?.nullIfEmpty()
            ?: repository?.getRequestHeaders()?.get(CommonHeaders.USER_AGENT)
        browserWebView.configureForParser(userAgent)
        // No onCreateWindow handler exists here, so with multiple windows enabled window.open() (used by site
        // comment/profile modals) is silently dropped and the page stays stuck behind its loading overlay.
        // Single-window mode makes such calls load in this WebView instead.
        browserWebView.settings.setSupportMultipleWindows(false)

        onCreate2(savedInstanceState, mangaSource, repository)
    }

    private val browserToolbar by lazy { com.google.android.material.appbar.MaterialToolbar(this) }

    protected fun setBrowserToolbarVisible(visible: Boolean) {
        shouldShowBrowserToolbar = visible
    }

    protected fun setBrowserContentAlpha(alpha: Float) {
        webViewContentAlpha = alpha
        if (::browserWebView.isInitialized) {
            browserWebView.alpha = alpha
        }
    }

    protected fun setBrowserProgressVisible(visible: Boolean) {
        isBrowserLoading = visible
    }

    protected fun setDisplayHomeAsUp(isEnabled: Boolean, showUpAsClose: Boolean) {
        supportActionBar?.run {
            setDisplayHomeAsUpEnabled(isEnabled)
            if (showUpAsClose) {
                setHomeAsUpIndicator(androidx.appcompat.R.drawable.abc_ic_clear_material)
            }
        }
    }

    protected abstract fun onCreate2(
        savedInstanceState: Bundle?,
        source: ContentSource,
        repository: ParserContentRepository?
    )

    override fun onPause() {
        if (::browserWebView.isInitialized) {
            browserWebView.onPause()
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (::browserWebView.isInitialized) {
            browserWebView.onResume()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::browserWebView.isInitialized) {
            with(browserWebView) {
                stopLoading()
                loadUrl("about:blank")
                onPause()
                clearHistory()
                removeAllViews()
                (parent as? ViewGroup)?.removeView(this)
                destroy()
            }
        }
    }

    override fun onLoadingStateChanged(isLoading: Boolean) {
        isBrowserLoading = isLoading
    }

    override fun onTitleChanged(title: CharSequence, subtitle: CharSequence?) {
        this.title = title
        supportActionBar?.subtitle = subtitle
    }

    override fun onPageFinished(webView: android.webkit.WebView, url: String) = Unit

    override fun onHistoryChanged() {
        onBackPressedCallback.onHistoryChanged()
    }
}
