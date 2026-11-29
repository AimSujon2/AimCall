package com.aimcall

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class CallHistoryEntry(
    val direction: String,
    val address: String,
    val timestamp: Long,
    val durationSeconds: Long,
    val result: String
)

class CallHistoryStore(context: Context) {
    private val preferences = context.getSharedPreferences("aimcall_call_history", Context.MODE_PRIVATE)

    @Synchronized
    fun getAll(): List<CallHistoryEntry> {
        val raw = preferences.getString(KEY_ENTRIES, "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            buildList {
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
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun removeAt(index: Int): Boolean {
        val entries = getAll()
        if (index !in entries.indices) return false
        val updated = JSONArray()
        entries.filterIndexed { itemIndex, _ -> itemIndex != index }.forEach { entry ->
            updated.put(
                JSONObject()
                    .put("direction", entry.direction)
                    .put("address", entry.address)
                    .put("timestamp", entry.timestamp)
                    .put("durationSeconds", entry.durationSeconds)
                    .put("result", entry.result)
            )
        }
        preferences.edit().putString(KEY_ENTRIES, updated.toString()).apply()
        return true
    }

    @Synchronized
    fun clear() {
        preferences.edit().remove(KEY_ENTRIES).apply()
    }

    @Synchronized
    fun add(entry: CallHistoryEntry) {
        val updated = JSONArray()
        updated.put(
            JSONObject()
                .put("direction", entry.direction)
                .put("address", entry.address)
                .put("timestamp", entry.timestamp)
                .put("durationSeconds", entry.durationSeconds)
                .put("result", entry.result)
        )
        getAll().take(MAX_ENTRIES - 1).forEach { old ->
            updated.put(
                JSONObject()
                    .put("direction", old.direction)
                    .put("address", old.address)
                    .put("timestamp", old.timestamp)
                    .put("durationSeconds", old.durationSeconds)
                    .put("result", old.result)
            )
        }
        preferences.edit().putString(KEY_ENTRIES, updated.toString()).apply()
    }

    companion object {
        private const val KEY_ENTRIES = "entries"
        private const val MAX_ENTRIES = 50
    }
}
