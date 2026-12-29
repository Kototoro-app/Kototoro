package org.skepsun.kototoro.sourcescore

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.InvalidAlgorithmParameterException
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreCrypto
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreUploadKeyState
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreUploadKeyStore

/**
 * The 32-byte source-score upload secret. It is sealed with an AES-GCM key that never leaves the Android Keystore, so
 * a copied preferences file is useless without this device. It is never part of backups or settings sync. When the
 * Keystore is unavailable or refuses a key, [isAvailable] and [getOrCreate] fail and nothing is written in plaintext.
 *
 * [read] distinguishes a missing secret from a temporary Keystore failure and an unrecoverable one, so a withdrawn
 * queue or an existing key is preserved on transient failures and never silently overwritten after a device restore.
 */
@Singleton
class SourceScoreKeyStore @Inject constructor(@ApplicationContext context: Context) : SourceScoreUploadKeyStore {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Volatile
    private var cached: ByteArray? = null

    /** Checks that the Keystore can be opened without creating the wrapping key as a side effect. */
    override fun isAvailable(): Boolean = runCatching {
        keyStore()
        true
    }.getOrDefault(false)

    override fun read(): SourceScoreUploadKeyState {
        cached?.let { return SourceScoreUploadKeyState.Present(it.copyOf()) }
        val sealed = prefs.getString(KEY_SEALED, null)
        val iv = prefs.getString(KEY_IV, null)
        if (sealed == null && iv == null) return SourceScoreUploadKeyState.NotFound
        if (sealed == null || iv == null) return SourceScoreUploadKeyState.Corrupted
        val store = try {
            keyStore()
        } catch (_: Exception) {
            return SourceScoreUploadKeyState.TransientUnavailable
        }
        val wrappingKey = try {
            existingKey(store)
        } catch (_: Exception) {
            return SourceScoreUploadKeyState.TransientUnavailable
        }
        // A sealed file restored without its device key cannot be opened here; never replace it silently.
        if (wrappingKey == null) return SourceScoreUploadKeyState.Corrupted
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, wrappingKey, GCMParameterSpec(TAG_BITS, decode(iv)))
            val key = cipher.doFinal(decode(sealed))
            if (key.size != SourceScoreCrypto.SECRET_BYTES) {
                SourceScoreUploadKeyState.Corrupted
            } else {
                cached = key
                SourceScoreUploadKeyState.Present(key.copyOf())
            }
        } catch (_: AEADBadTagException) {
            SourceScoreUploadKeyState.Corrupted
        } catch (_: BadPaddingException) {
            SourceScoreUploadKeyState.Corrupted
        } catch (_: InvalidKeyException) {
            SourceScoreUploadKeyState.Corrupted
        } catch (_: InvalidAlgorithmParameterException) {
            SourceScoreUploadKeyState.Corrupted
        } catch (_: IllegalArgumentException) {
            SourceScoreUploadKeyState.Corrupted
        } catch (_: Exception) {
            SourceScoreUploadKeyState.TransientUnavailable
        }
    }

    override fun getOrCreate(): ByteArray? = when (val state = read()) {
        is SourceScoreUploadKeyState.Present -> state.key
        // Temporary or unrecoverable: keep whatever is stored and let the caller decide (history protects it).
        SourceScoreUploadKeyState.TransientUnavailable,
        SourceScoreUploadKeyState.Corrupted -> null
        SourceScoreUploadKeyState.NotFound -> createAndSeal()
    }

    private fun createAndSeal(): ByteArray? {
        if (!isAvailable()) return null
        return runCatching {
            val secret = ByteArray(SourceScoreCrypto.SECRET_BYTES).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val wrappingKey = existingKey(keyStore()) ?: createKey()
            cipher.init(Cipher.ENCRYPT_MODE, wrappingKey)
            val sealed = cipher.doFinal(secret)
            val committed = prefs.edit()
                .putString(KEY_SEALED, encode(sealed))
                .putString(KEY_IV, encode(cipher.iv))
                .commit()
            if (!committed) {
                runCatching { keyStore().deleteEntry(ALIAS) }
                return null
            }
            cached = secret
            secret.copyOf()
        }.getOrNull()
    }

    override fun delete() {
        cached = null
        prefs.edit().clear().commit()
        runCatching { keyStore().deleteEntry(ALIAS) }
    }

    private fun keyStore() = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun existingKey(store: KeyStore = keyStore()): SecretKey? =
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey

    private fun createKey(): SecretKey =
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()

    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun decode(text: String) = Base64.decode(text, Base64.NO_WRAP)

    internal companion object {
        const val PREFS = "source_score_upload_key"
        const val KEY_SEALED = "sealed_secret"
        const val KEY_IV = "iv"
        const val ALIAS = "kototoro_source_score_upload"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
    }
}
