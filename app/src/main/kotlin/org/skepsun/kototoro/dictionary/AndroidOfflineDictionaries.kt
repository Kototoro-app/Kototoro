package org.skepsun.kototoro.dictionary

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.dictionary.DictionaryDocument
import org.skepsun.kototoro.core.dictionary.StarDictLibrary
import org.skepsun.kototoro.core.ui.settings.OfflineDictionaryManager
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object OfflineDictionaryModule {
    @Provides
    @Singleton
    fun library(@ApplicationContext context: Context) = StarDictLibrary(File(context.noBackupFilesDir, "stardict"))
}

private class LocalDocuments : ActivityResultContracts.OpenMultipleDocuments() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

@Composable
internal fun AndroidOfflineDictionaryManager(library: StarDictLibrary, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<CompletableDeferred<List<Uri>>?>(null) }
    val picker = rememberLauncherForActivityResult(remember { LocalDocuments() }) { uris -> pending?.complete(uris) }
    OfflineDictionaryManager(library, importFiles = {
        val selection = CompletableDeferred<List<Uri>>()
        pending = selection
        try {
            picker.launch(arrayOf("*/*"))
            val uris = selection.await()
            if (uris.isNotEmpty()) importDictionaryDocuments(context, library, uris)
        } finally {
            pending = null
        }
    }, onDismiss = onDismiss)
}

internal suspend fun importDictionaryDocuments(context: Context, library: StarDictLibrary, uris: List<Uri>) =
    withContext(Dispatchers.IO) {
        require(uris.size in 3..4 && uris.distinct().size == uris.size)
        val resolver = context.contentResolver
        library.import(uris.map { uri ->
            require(uri.scheme == ContentResolver.SCHEME_CONTENT)
            val authority = requireNotNull(uri.authority)
            require('@' !in authority)
            val provider = requireNotNull(context.packageManager.resolveContentProvider(authority, 0))
            require(provider.applicationInfo.uid != context.applicationInfo.uid)
            val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                require(it.moveToFirst())
                it.getString(0)
            }
            DictionaryDocument(requireNotNull(name)) { requireNotNull(resolver.openInputStream(uri)) }
        })
    }
