package com.aimcall

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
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
    val srtpEnabled: Boolean = false,
    val stunEnabled: Boolean = false,
    val iceEnabled: Boolean = false,
    val stunServer: String = ""
) {
    val id: String get() = "$username@$domain"
}

/**
 * Multiple SIP accounts encrypted as one AES-256-GCM blob. Existing single-account
 * JSONObject blobs are migrated in memory and rewritten as a JSONArray on next save.
 */
class SecureSipAccountStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("secure_sip_account", Context.MODE_PRIVATE)

    @Synchronized
    fun save(account: SipAccount) {
        val accounts = loadAll().filterNot { it.id.equals(account.id, true) } + account
        saveAll(accounts)
        preferences.edit().putString(KEY_ACTIVE_ID, account.id).apply()
    }

    @Synchronized
    fun saveAll(accounts: List<SipAccount>) {
        val array = JSONArray()
        accounts.distinctBy { it.id.lowercase() }.forEach { account ->
            array.put(JSONObject()
                .put("username", account.username)
                .put("password", account.password)
                .put("domain", account.domain)
                .put("port", account.port)
                .put("tlsEnabled", account.tlsEnabled)
                .put("srtpEnabled", account.srtpEnabled)
                .put("stunEnabled", account.stunEnabled)
                .put("iceEnabled", account.iceEnabled)
                .put("stunServer", account.stunServer))
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.iv + cipher.doFinal(array.toString().toByteArray(Charsets.UTF_8))
        check(preferences.edit().putString(KEY_CIPHERTEXT, Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit()) {
            "Could not save encrypted SIP accounts"
        }
    }

    @Synchronized
    fun loadAll(): List<SipAccount> {
        val encoded = preferences.getString(KEY_CIPHERTEXT, null) ?: return emptyList()
        return try {
            val encrypted = Base64.decode(encoded, Base64.NO_WRAP)
            require(encrypted.size > GCM_IV_LENGTH_BYTES) { "Invalid encrypted SIP accounts" }
            val iv = encrypted.copyOfRange(0, GCM_IV_LENGTH_BYTES)
            val cipherText = encrypted.copyOfRange(GCM_IV_LENGTH_BYTES, encrypted.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            val plain = String(cipher.doFinal(cipherText), Charsets.UTF_8)
            if (plain.trimStart().startsWith("{")) {
                listOf(parseAccount(JSONObject(plain)))
            } else {
                val array = JSONArray(plain)
                buildList { for (i in 0 until array.length()) add(parseAccount(array.getJSONObject(i))) }
            }.filter { it.username.isNotBlank() && it.password.isNotBlank() && it.domain.isNotBlank() && it.port in 1..65535 }
        } catch (_: Exception) {
            // Preserve ciphertext for diagnosis; do not silently erase encrypted credentials.
            emptyList()
        }
    }

    @Synchronized
    fun load(): SipAccount? {
        val accounts = loadAll()
        val activeId = preferences.getString(KEY_ACTIVE_ID, null)
        return accounts.firstOrNull { it.id.equals(activeId, true) } ?: accounts.firstOrNull()
    }

    @Synchronized
    fun setActive(accountId: String): SipAccount? {
        val account = loadAll().firstOrNull { it.id.equals(accountId, true) } ?: return null
        check(preferences.edit().putString(KEY_ACTIVE_ID, account.id).commit()) { "Could not select SIP account" }
        return account
    }

    @Synchronized
    fun remove(accountId: String): SipAccount? {
        val accounts = loadAll()
        val removed = accounts.firstOrNull { it.id.equals(accountId, true) } ?: return null
        val remaining = accounts.filterNot { it.id.equals(accountId, true) }
        saveAll(remaining)
        if (preferences.getString(KEY_ACTIVE_ID, null).equals(removed.id, true)) {
            preferences.edit().putString(KEY_ACTIVE_ID, remaining.firstOrNull()?.id).apply()
        }
        return removed
    }

    @Synchronized
    fun clear() {
        preferences.edit().remove(KEY_CIPHERTEXT).remove(KEY_ACTIVE_ID).apply()
    }

    private fun parseAccount(json: JSONObject) = SipAccount(
        username = json.getString("username"),
        password = json.getString("password"),
        domain = json.getString("domain"),
        port = json.getInt("port"),
        tlsEnabled = json.optBoolean("tlsEnabled", false),
        srtpEnabled = json.optBoolean("srtpEnabled", false),
        stunEnabled = json.optBoolean("stunEnabled", false),
        iceEnabled = json.optBoolean("iceEnabled", false),
        stunServer = json.optString("stunServer", "")
    )

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "aimcall_sip_credentials_v1"
        const val KEY_CIPHERTEXT = "encrypted_account"
        const val KEY_ACTIVE_ID = "active_account_id"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_LENGTH_BYTES = 12
        const val GCM_TAG_LENGTH_BITS = 128
    }
}
