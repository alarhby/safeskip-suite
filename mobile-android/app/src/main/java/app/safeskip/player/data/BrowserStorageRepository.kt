package app.safeskip.player.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class BrowserBookmark(
    val id: String,
    val title: String,
    val url: String,
    val addedAtMs: Long = System.currentTimeMillis(),
)

data class BrowserHistoryEntry(
    val url: String,
    val title: String,
    val visitedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Persistent local storage for SafeSkip Web Browser bookmarks, browsing history,
 * and last visited URL.
 */
class BrowserStorageRepository(context: Context) {

    private val prefs = context.getSharedPreferences("safeskip_browser_prefs", Context.MODE_PRIVATE)
    private val bookmarksFile = File(context.filesDir, "safeskip_bookmarks_v1.json")
    private val historyFile = File(context.filesDir, "safeskip_history_v1.json")

    fun getLastUrl(): String =
        prefs.getString("last_url", null)?.takeIf { it.startsWith("http") } ?: "https://animee4up.com"

    fun saveLastUrl(url: String) {
        if (url.startsWith("http://") || url.startsWith("https://")) {
            prefs.edit().putString("last_url", url).apply()
        }
    }

    fun loadBookmarks(): List<BrowserBookmark> {
        if (!bookmarksFile.exists()) {
            val defaults = listOf(
                BrowserBookmark("bm_1", "Anime4Up", "https://animee4up.com"),
                BrowserBookmark("bm_2", "Google", "https://www.google.com"),
                BrowserBookmark("bm_3", "YouTube", "https://m.youtube.com"),
            )
            saveBookmarks(defaults)
            return defaults
        }
        return runCatching {
            val arr = JSONArray(bookmarksFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        BrowserBookmark(
                            id = o.optString("id", "bm_$i"),
                            title = o.optString("title", o.optString("url")),
                            url = o.optString("url"),
                            addedAtMs = o.optLong("addedAtMs", System.currentTimeMillis()),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveBookmarks(items: List<BrowserBookmark>) {
        val arr = JSONArray()
        items.forEach { bm ->
            arr.put(
                JSONObject().apply {
                    put("id", bm.id)
                    put("title", bm.title)
                    put("url", bm.url)
                    put("addedAtMs", bm.addedAtMs)
                }
            )
        }
        runCatching { bookmarksFile.writeText(arr.toString(2), Charsets.UTF_8) }
    }

    fun toggleBookmark(current: List<BrowserBookmark>, title: String, url: String): Pair<List<BrowserBookmark>, Boolean> {
        val cleanUrl = url.trim()
        val exists = current.any { it.url.equals(cleanUrl, ignoreCase = true) }
        val next = if (exists) {
            current.filterNot { it.url.equals(cleanUrl, ignoreCase = true) }
        } else {
            listOf(
                BrowserBookmark(
                    id = "bm_${System.currentTimeMillis()}",
                    title = title.ifBlank { cleanUrl },
                    url = cleanUrl,
                )
            ) + current
        }
        saveBookmarks(next)
        return next to !exists
    }

    fun deleteBookmark(current: List<BrowserBookmark>, id: String): List<BrowserBookmark> {
        val next = current.filterNot { it.id == id }
        saveBookmarks(next)
        return next
    }

    fun loadHistory(): List<BrowserHistoryEntry> {
        if (!historyFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(historyFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        BrowserHistoryEntry(
                            url = o.optString("url"),
                            title = o.optString("title", o.optString("url")),
                            visitedAtMs = o.optLong("visitedAtMs", System.currentTimeMillis()),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun recordHistory(current: List<BrowserHistoryEntry>, url: String, title: String): List<BrowserHistoryEntry> {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return current
        val deduped = current.filterNot { it.url == url }
        val next = (listOf(BrowserHistoryEntry(url = url, title = title.ifBlank { url })) + deduped).take(80)
        val arr = JSONArray()
        next.forEach { h ->
            arr.put(
                JSONObject().apply {
                    put("url", h.url)
                    put("title", h.title)
                    put("visitedAtMs", h.visitedAtMs)
                }
            )
        }
        runCatching { historyFile.writeText(arr.toString(2), Charsets.UTF_8) }
        return next
    }

    fun clearHistory(): List<BrowserHistoryEntry> {
        runCatching { if (historyFile.exists()) historyFile.delete() }
        return emptyList()
    }
}
