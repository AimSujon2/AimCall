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

data class CallHistoryEntry(
    val direction: String,
    val address: String,
    val timestamp: Long,
    val durationSeconds: Long,
    val result: String
)

/**
 * Keeps call history encrypted with an AES-256-GCM key held by Android Keystore.
 *
 * On first access, legacy plaintext JSON is encrypted and committed before the
 * plaintext preference is removed. If encryption or commit fails, legacy data
 * remains untouched. If encrypted data cannot be decrypted, its ciphertext is
 * preserved for diagnosis/recovery rather than silently deleting it.
 */
class CallHistoryStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun getAll(): List<CallHistoryEntry> {
        val encrypted = preferences.getString(KEY_ENCRYPTED_ENTRIES, null)
        if (encrypted != null) {
            return runCatching { decodeEntries(decrypt(Base64.decode(encrypted, Base64.NO_WRAP)).toString(Charsets.UTF_8)) }
                .getOrDefault(emptyList())
        }

        val legacy = preferences.getString(KEY_LEGACY_ENTRIES, null) ?: return emptyList()
        return try {
            val entries = decodeEntries(legacy)
            // Persist ciphertext first. Never remove the legacy copy unless this succeeds.
            val encoded = Base64.encodeToString(encrypt(legacy.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
            check(
                preferences.edit()
                    .putString(KEY_ENCRYPTED_ENTRIES, encoded)
                    .remove(KEY_LEGACY_ENTRIES)
                    .commit()
            ) { "Could not securely migrate call history" }
            entries
        } catch (error: Exception) {
            // Keep legacy content intact if migration fails; callers can still see it.
            runCatching { decodeEntries(legacy) }.getOrDefault(emptyList())
        }
    }

    @Synchronized
    fun removeAt(index: Int): Boolean {
        val entries = getAll()
        if (index !in entries.indices) return false
        saveEntries(entries.filterIndexed { itemIndex, _ -> itemIndex != index })
        return true
    }

    @Synchronized
    fun clear() {
        check(
            preferences.edit()
                .remove(KEY_ENCRYPTED_ENTRIES)
                .remove(KEY_LEGACY_ENTRIES)
                .commit()
        ) { "Could not clear call history" }
    }

    @Synchronized
    fun add(entry: CallHistoryEntry) {
        // Never overwrite an existing encrypted history blob that fails authentication.
        val storedCiphertext = preferences.getString(KEY_ENCRYPTED_ENTRIES, null)
        if (storedCiphertext != null) {
            val readable = runCatching {
                decodeEntries(decrypt(Base64.decode(storedCiphertext, Base64.NO_WRAP)).toString(Charsets.UTF_8))
            }.getOrNull() ?: return
            saveEntries((listOf(entry) + readable).take(MAX_ENTRIES))
            return
        }
        saveEntries((listOf(entry) + getAll()).take(MAX_ENTRIES))
    }

    private fun saveEntries(entries: List<CallHistoryEntry>) {
        val payload = JSONArray()
        entries.take(MAX_ENTRIES).forEach { entry ->
            payload.put(
                JSONObject()
                    .put("direction", entry.direction)
                    .put("address", entry.address)
                    .put("timestamp", entry.timestamp)
                    .put("durationSeconds", entry.durationSeconds)
                    .put("result", entry.result)
            )
        }
        val encoded = Base64.encodeToString(
            encrypt(payload.toString().toByteArray(Charsets.UTF_8)),
            Base64.NO_WRAP
        )
        check(
            preferences.edit()
                .putString(KEY_ENCRYPTED_ENTRIES, encoded)
                .remove(KEY_LEGACY_ENTRIES)
                .commit()
        ) { "Could not save encrypted call history" }
    }

    private fun decodeEntries(raw: String): List<CallHistoryEntry> {
        val array = JSONArray(raw)
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                add(
                    CallHistoryEntry(
                        direction = item.optString("direction", "OUTGOING"),
                        address = item.optString("address", "Unknown"),
                        timestamp = item.optLong("timestamp"),
                        durationSeconds = item.optLong("durationSeconds"),
                        result = item.optString("result", "ENDED")
                    )
                )
            }
        }
    }

    private fun encrypt(plainText: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        return cipher.iv + cipher.doFinal(plainText)
    }

    private fun decrypt(encrypted: ByteArray): ByteArray {
        require(encrypted.size > GCM_IV_LENGTH_BYTES) { "Invalid encrypted call history" }
        val iv = encrypted.copyOfRange(0, GCM_IV_LENGTH_BYTES)
        val ciphertext = encrypted.copyOfRange(GCM_IV_LENGTH_BYTES, encrypted.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        return cipher.doFinal(ciphertext)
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
        const val PREFERENCES_NAME = "aimcall_call_history"
        const val KEY_LEGACY_ENTRIES = "entries"
        const val KEY_ENCRYPTED_ENTRIES = "encrypted_entries"
        const val KEY_ALIAS = "aimcall_call_history_v1"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_LENGTH_BYTES = 12
        const val GCM_TAG_LENGTH_BITS = 128
        const val MAX_ENTRIES = 200
    }
}
