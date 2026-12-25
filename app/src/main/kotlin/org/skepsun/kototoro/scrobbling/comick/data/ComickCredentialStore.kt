package org.skepsun.kototoro.scrobbling.comick.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.skepsun.kototoro.scrobbling.common.data.ScrobblerStorage
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Device-local secrets. A single authenticated ciphertext contains each complete credential record. */
internal class ComickCredentialStore(private val storage: ScrobblerStorage) {
    @Synchronized
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build())
            generateKey()
        }
    }

    fun read(name: String): String? = storage[name]?.let { encoded ->
        runCatching {
            val bytes = Base64.getDecoder().decode(encoded)
            require(bytes.size > IV_LENGTH + 16)
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOf(IV_LENGTH)))
                updateAAD(name.toByteArray())
                doFinal(bytes.copyOfRange(IV_LENGTH, bytes.size)).decodeToString()
            }
        }.getOrNull()
    }

    fun write(name: String, value: String?) {
        if (value == null) {
            storage.setSync(name, null)
            return
        }
        val ciphertext = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, key())
            require(iv.size == IV_LENGTH)
            updateAAD(name.toByteArray())
            iv + doFinal(value.toByteArray())
        }
        storage.setSync(name, Base64.getEncoder().encodeToString(ciphertext))
    }

    private companion object {
        const val ALIAS = "kototoro.comick.oauth.v1"
        const val IV_LENGTH = 12
    }
}
