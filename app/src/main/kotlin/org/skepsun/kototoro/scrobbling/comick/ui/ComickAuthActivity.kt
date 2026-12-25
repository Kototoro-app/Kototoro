package org.skepsun.kototoro.scrobbling.comick.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.ui.BaseComposeActivity
import org.skepsun.kototoro.core.ui.adaptive.TvTextButton
import org.skepsun.kototoro.core.ui.buttons.Button
import org.skepsun.kototoro.core.ui.progress.CircularProgressIndicator
import org.skepsun.kototoro.scrobbling.comick.data.ComickRepository
import org.skepsun.kototoro.scrobbling.comick.domain.ComickScrobbler
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.ui.config.ScrobblerConfigActivity
import javax.inject.Inject

@AndroidEntryPoint
class ComickAuthActivity : BaseComposeActivity() {
    private val model: ComickAuthViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consumeCallback(intent)
        setComposeContent {
            val loading by model.loading.collectAsStateWithLifecycle()
            val failed by model.failed.collectAsStateWithLifecycle()
            val succeeded by model.succeeded.collectAsStateWithLifecycle()
            val outgoing by model.outgoing.collectAsStateWithLifecycle()
            val uriHandler = LocalUriHandler.current
            LaunchedEffect(outgoing) {
                val url = outgoing ?: return@LaunchedEffect
                model.outgoing.value = null
                try {
                    uriHandler.openUri(url)
                } catch (_: Exception) {
                    model.failed.value = true
                }
            }
            LaunchedEffect(succeeded) {
                if (succeeded) {
                    startActivity(Intent(this@ComickAuthActivity, ScrobblerConfigActivity::class.java)
                        .putExtra(AppRouter.KEY_ID, ScrobblerService.COMICK.id))
                    finish()
                }
            }
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.comick), style = MaterialTheme.typography.headlineSmall)
                Button(enabled = !loading, onClick = model::begin) {
                    Text(stringResource(R.string.comick_browser_login))
                }
                if (failed) Text(stringResource(R.string.comick_auth_failed), color = MaterialTheme.colorScheme.error)
                if (loading) CircularProgressIndicator()
                TvTextButton(onClick = ::finish) { Text(stringResource(android.R.string.cancel)) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeCallback(intent)
    }

    private fun consumeCallback(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        // Android's intent filter cannot constrain a path without a host. Validate the complete
        // registered private-use URI, not just a matching scheme.
        if (uri.scheme != "org.skepsun.kototoro" || uri.encodedAuthority != null ||
            uri.encodedPath != "/oauth/comick" || uri.fragment != null) {
            intent.data = null
            model.failed.value = true
            return
        }
        val callback = uri.toString()
        intent.data = null // Avoid replay after a configuration change.
        model.complete(callback)
    }
}

@HiltViewModel
class ComickAuthViewModel @Inject constructor(
    private val repository: ComickRepository,
    private val scrobbler: ComickScrobbler,
) : ViewModel() {
    val loading = MutableStateFlow(false)
    val failed = MutableStateFlow(false)
    val succeeded = MutableStateFlow(false)
    val outgoing = MutableStateFlow<String?>(null)

    fun begin() = runAuth {
        outgoing.value = repository.beginAuthorization()
    }

    fun complete(callback: String) = runAuth {
        scrobbler.authorize(callback)
        succeeded.value = true
    }

    private fun runAuth(action: suspend () -> Unit) {
        if (succeeded.value || !loading.compareAndSet(false, true)) return
        failed.value = false
        viewModelScope.launch(Dispatchers.IO) {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed.value = true
            } finally {
                loading.value = false
            }
        }
    }
}
