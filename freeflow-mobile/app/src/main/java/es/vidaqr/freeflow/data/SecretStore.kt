package es.vidaqr.freeflow.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores the Groq API key encrypted with an AES-GCM key that never leaves the Android Keystore.
 * The decrypted key is cached in memory for the process lifetime to avoid repeated Keystore IPC.
 */
class SecretStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("secure", Context.MODE_PRIVATE)

    fun hasApiKey(): Boolean = cached != null || prefs.contains(PREF_KEY)

    fun getApiKey(): String? {
        cached?.let { return it }
        val stored = prefs.getString(PREF_KEY, null) ?: return null
        return try {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            val iv = bytes.copyOfRange(0, IV_LEN)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(bytes, IV_LEN, bytes.size - IV_LEN), Charsets.UTF_8).also { cached = it }
        } catch (e: Exception) {
            // Keystore key lost (e.g. device restore): the ciphertext is useless, ask again.
            prefs.edit().remove(PREF_KEY).apply()
            null
        }
    }

    fun setApiKey(value: String) {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val out = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(PREF_KEY, Base64.encodeToString(out, Base64.NO_WRAP)).apply()
        cached = value
    }

    fun clear() {
        prefs.edit().remove(PREF_KEY).apply()
        cached = null
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    companion object {
        private const val ALIAS = "groq_api_key"
        private const val PREF_KEY = "groq_api_key"
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val IV_LEN = 12

        // Process-wide: the service and the activities share the same decrypted value.
        @Volatile private var cached: String? = null
    }
}
