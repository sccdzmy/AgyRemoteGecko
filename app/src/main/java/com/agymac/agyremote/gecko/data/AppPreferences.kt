package com.agymac.agyremote.gecko.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class RemoteBookmark(
    val id: String,
    val name: String,
    val url: String
)

class AppPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("agy_gecko_prefs", Context.MODE_PRIVATE)

    fun getCurrentUrl(): String {
        return prefs.getString("last_url", DEFAULT_REMOTE_URL) ?: DEFAULT_REMOTE_URL
    }

    fun setCurrentUrl(url: String) {
        prefs.edit().putString("last_url", url.trim()).apply()
    }

    fun isKeepAliveEnabled(): Boolean = prefs.getBoolean("keep_alive_enabled", false)

    fun setKeepAliveEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("keep_alive_enabled", enabled).apply()
    }

    fun getDriveFolderId(): String? = prefs.getString("drive_inbox_folder_id", null)

    fun setDriveFolderId(folderId: String?) {
        prefs.edit().putString("drive_inbox_folder_id", folderId).apply()
    }

    fun getBookmarks(): List<RemoteBookmark> {
        val raw = prefs.getString("remote_bookmarks_json", null)
        if (raw.isNullOrBlank()) {
            val defaults = listOf(
                RemoteBookmark("default_1", "Antigravity 默认入口", DEFAULT_REMOTE_URL)
            )
            saveBookmarks(defaults)
            return defaults
        }
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(
                        RemoteBookmark(
                            id = obj.optString("id", "bm_$i"),
                            name = obj.optString("name", "未命名设备"),
                            url = obj.optString("url", DEFAULT_REMOTE_URL)
                        )
                    )
                }
            }
        }.getOrElse { emptyList() }
    }

    fun saveBookmarks(bookmarks: List<RemoteBookmark>) {
        val array = JSONArray()
        bookmarks.forEach { bm ->
            array.put(JSONObject().apply {
                put("id", bm.id)
                put("name", bm.name)
                put("url", bm.url)
            })
        }
        prefs.edit().putString("remote_bookmarks_json", array.toString()).apply()
    }

    fun addOrUpdateBookmark(name: String, url: String): List<RemoteBookmark> {
        val cleanUrl = url.trim()
        val cleanName = name.trim().ifEmpty { cleanUrl }
        val current = getBookmarks().toMutableList()
        val idx = current.indexOfFirst { it.url == cleanUrl }
        if (idx >= 0) {
            current[idx] = current[idx].copy(name = cleanName)
        } else {
            current.add(RemoteBookmark("bm_${System.currentTimeMillis()}", cleanName, cleanUrl))
        }
        saveBookmarks(current)
        return current
    }

    fun removeBookmark(id: String): List<RemoteBookmark> {
        val updated = getBookmarks().filterNot { it.id == id }
        saveBookmarks(updated)
        return updated
    }

    companion object {
        const val DEFAULT_REMOTE_URL = "https://antigravity.google.com/"
    }
}
