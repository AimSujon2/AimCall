package com.aimcall

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CallHistoryStoreTest {
    private lateinit var context: Context
    private lateinit var preferences: android.content.SharedPreferences
    private lateinit var store: CallHistoryStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        preferences = context.getSharedPreferences("aimcall_call_history", Context.MODE_PRIVATE)
        store = CallHistoryStore(context)
        store.clear()
    }

    @After
    fun tearDown() {
        store.clear()
    }

    @Test
    fun addAndRead_roundTripsEncryptedEntry() {
        val entry = CallHistoryEntry("OUTGOING", "sip:1001@example.com", 1_700_000_000_000, 73, "ENDED")

        store.add(entry)

        assertEquals(listOf(entry), store.getAll())
        assertNotNull(preferences.getString("encrypted_entries", null))
        assertFalse(preferences.contains("entries"))
    }

    @Test
    fun legacyPlaintext_isMigratedToEncryptedStorage() {
        val legacyJson = """[{"direction":"INCOMING","address":"sip:2002@example.com","timestamp":1700000000000,"durationSeconds":42,"result":"MISSED"}]"""
        preferences.edit().putString("entries", legacyJson).commit()

        val migrated = store.getAll()

        assertEquals(1, migrated.size)
        assertEquals("INCOMING", migrated.single().direction)
        assertEquals("sip:2002@example.com", migrated.single().address)
        assertNotNull(preferences.getString("encrypted_entries", null))
        assertFalse(preferences.contains("entries"))
    }

    @Test
    fun addRetainsOnlyNewestTwoHundredEntries() {
        repeat(205) { index ->
            store.add(
                CallHistoryEntry(
                    direction = "OUTGOING",
                    address = "sip:$index@example.com",
                    timestamp = index.toLong(),
                    durationSeconds = index.toLong(),
                    result = "ENDED"
                )
            )
        }

        val entries = store.getAll()
        assertEquals(200, entries.size)
        assertEquals("sip:204@example.com", entries.first().address)
        assertEquals("sip:5@example.com", entries.last().address)
    }

    @Test
    fun unreadableCiphertext_isPreservedAndNotOverwrittenByAdd() {
        val damaged = Base64.encodeToString(byteArrayOf(1, 2, 3, 4), Base64.NO_WRAP)
        preferences.edit().putString("encrypted_entries", damaged).commit()

        assertTrue(store.getAll().isEmpty())
        store.add(CallHistoryEntry("OUTGOING", "sip:3003@example.com", 1L, 1L, "ENDED"))

        assertEquals(damaged, preferences.getString("encrypted_entries", null))
    }

    @Test
    fun clear_removesEncryptedAndLegacyHistory() {
        store.add(CallHistoryEntry("OUTGOING", "sip:4004@example.com", 1L, 1L, "ENDED"))
        preferences.edit().putString("entries", "[]").commit()

        store.clear()

        assertFalse(preferences.contains("encrypted_entries"))
        assertFalse(preferences.contains("entries"))
        assertTrue(store.getAll().isEmpty())
    }
}
