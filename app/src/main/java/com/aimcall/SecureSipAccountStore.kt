package com.aimcall

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class SipAccount(
    val username: String,
    val password: String,
    val domain: String,
    val port: Int,
    val tlsEnabled: Boolean = false,
    val srtpEnabled: Boolean = false
)

/**
 * Stores SIP credentials encrypted with an AES-256 key held by Android Keystore.
 * The encryption key is non-exportable and the preference file contains ciphertext only.
 */
class SecureSipAccountStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences("secure_sip_account", Context.MODE_PRIVATE)

    @Synchronized
    fun save(account: SipAccount) {
        val payload = JSONObject()
            .put("username", account.username)
            .put("password", account.password)
            .put("domain", account.domain)
            .put("port", account.port)
            .put("tlsEnabled", account.tlsEnabled)
            .put("srtpEnabled", account.srtpEnabled)
            .toString()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.iv + cipher.doFinal(payload.toByteArray(Charsets.UTF_8))
        check(preferences.edit().putString(KEY_CIPHERTEXT, Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit()) {
            "Could not save encrypted SIP account"
        }
    }

    @Synchronized
    fun load(): SipAccount? {
        val encoded = preferences.getString(KEY_CIPHERTEXT, null) ?: return null
        return try {
            val encrypted = Base64.decode(encoded, Base64.NO_WRAP)
            require(encrypted.size > GCM_IV_LENGTH_BYTES) { "Invalid encrypted SIP account" }
            val iv = encrypted.copyOfRange(0, GCM_IV_LENGTH_BYTES)
            val ciphertext = encrypted.copyOfRange(GCM_IV_LENGTH_BYTES, encrypted.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            val json = JSONObject(String(cipher.doFinal(ciphertext), Charsets.UTF_8))
            val account = SipAccount(
                username = json.getString("username"),
                password = json.getString("password"),
                domain = json.getString("domain"),
                port = json.getInt("port"),
                tlsEnabled = json.optBoolean("tlsEnabled", false),
                srtpEnabled = json.optBoolean("srtpEnabled", false)
            )
            if (account.username.isBlank() || account.password.isBlank() ||
                account.domain.isBlank() || account.port !in 1..65535
            ) null else account
        } catch (_: Exception) {
            // Do not repeatedly retry corrupt data or credentials whose Keystore key was invalidated.
            preferences.edit().remove(KEY_CIPHERTEXT).apply()
            null
        }
    }

    @Synchronized
    fun clear() {
        preferences.edit().remove(KEY_CIPHERTEXT).apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "aimcall_sip_credentials_v1"
        const val KEY_CIPHERTEXT = "encrypted_account"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_LENGTH_BYTES = 12
        const val GCM_TAG_LENGTH_BITS = 128
    }
}
