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

/** Encrypted local storage for per-SIP-address call notes. */
class CallNotesStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("aimcall_call_notes", Context.MODE_PRIVATE)

    @Synchronized
    fun getNote(address: String): String {
        if (address.isBlank()) return ""
        val stored = prefs.getString(KEY_NOTES, null) ?: return ""
        return runCatching {
            val json = JSONObject(decrypt(Base64.decode(stored, Base64.NO_WRAP)).toString(Charsets.UTF_8))
            json.optString(address, "")
        }.getOrDefault("")
    }

    @Synchronized
    fun saveNote(address: String, note: String) {
        if (address.isBlank()) return
        val existing = prefs.getString(KEY_NOTES, null)
        val notes = if (existing == null) JSONObject() else runCatching {
            JSONObject(decrypt(Base64.decode(existing, Base64.NO_WRAP)).toString(Charsets.UTF_8))
        }.getOrElse { throw IllegalStateException("Saved call notes could not be decrypted; existing data was preserved", it) }
        if (note.isBlank()) notes.remove(address) else notes.put(address, note)
        val encrypted = Base64.encodeToString(encrypt(notes.toString().toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        check(prefs.edit().putString(KEY_NOTES, encrypted).commit()) { "Could not save call note securely" }
    }

    private fun readAll(): JSONObject {
        val stored = prefs.getString(KEY_NOTES, null) ?: return JSONObject()
        return runCatching { JSONObject(decrypt(Base64.decode(stored, Base64.NO_WRAP)).toString(Charsets.UTF_8)) }
            .getOrElse { JSONObject() }
    }

    private fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        return cipher.iv + cipher.doFinal(plain)
    }

    private fun decrypt(data: ByteArray): ByteArray {
        require(data.size > IV_BYTES) { "Invalid encrypted call notes" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_BITS, data.copyOfRange(0, IV_BYTES)))
        return cipher.doFinal(data.copyOfRange(IV_BYTES, data.size))
    }

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build())
        }.generateKey()
    }

    private companion object {
        const val KEY_NOTES = "encrypted_notes"
        const val KEY_ALIAS = "aimcall_call_notes_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
