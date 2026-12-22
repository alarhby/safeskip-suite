package app.safeskip.player.data

import android.content.Context
import app.safeskip.player.model.SafeSkipProfile
import app.safeskip.player.model.SkipAction
import app.safeskip.player.model.SkipCategory
import app.safeskip.player.model.SkipInterval
import app.safeskip.player.model.SourceType
import app.safeskip.player.model.UserPlaylist
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Local persistent storage for user-created playlists and extracted web video items
 * (including captured Referer / User-Agent / Cookie HTTP headers for direct playback).
 */
class PlaylistRepository(context: Context) {

    private val storageFile = File(context.filesDir, "safeskip_playlists_v1.json")

    fun loadPlaylists(): List<UserPlaylist> {
        if (!storageFile.exists()) {
            val initial = listOf(
                UserPlaylist(id = "pl_favorites", name = "المفضلة"),
                UserPlaylist(id = "pl_watch_later", name = "المشاهدة لاحقاً"),
            )
            savePlaylists(initial)
            return initial
        }
        return runCatching {
            val root = JSONArray(storageFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until root.length()) {
                    add(parsePlaylist(root.getJSONObject(i)))
                }
            }
        }.getOrElse {
            listOf(UserPlaylist(id = "pl_favorites", name = "المفضلة"))
        }
    }

    fun savePlaylists(playlists: List<UserPlaylist>) {
        val arr = JSONArray()
        for (pl in playlists) {
            arr.put(serializePlaylist(pl))
        }
        runCatching {
            storageFile.writeText(arr.toString(2), Charsets.UTF_8)
        }
    }

    fun createPlaylist(current: List<UserPlaylist>, name: String): List<UserPlaylist> {
        val clean = name.trim()
        if (clean.isEmpty()) return current
        val next = current + UserPlaylist(id = "pl_${System.currentTimeMillis()}", name = clean)
        savePlaylists(next)
        return next
    }

    fun deletePlaylist(current: List<UserPlaylist>, playlistId: String): List<UserPlaylist> {
        val next = current.filterNot { it.id == playlistId }
        savePlaylists(next)
        return next
    }

    fun addItemToPlaylist(
        current: List<UserPlaylist>,
        playlistId: String,
        item: SafeSkipProfile,
    ): List<UserPlaylist> {
        val next = current.map { pl ->
            if (pl.id != playlistId) pl
            else {
                val filtered = pl.items.filterNot { it.sourceUrl == item.sourceUrl }
                pl.copy(items = listOf(item) + filtered)
            }
        }
        savePlaylists(next)
        return next
    }

    fun removeItemFromPlaylist(
        current: List<UserPlaylist>,
        playlistId: String,
        itemId: String,
    ): List<UserPlaylist> {
        val next = current.map { pl ->
            if (pl.id != playlistId) pl
            else pl.copy(items = pl.items.filterNot { it.id == itemId })
        }
        savePlaylists(next)
        return next
    }

    private fun serializePlaylist(pl: UserPlaylist): JSONObject {
        val itemsArr = JSONArray()
        for (item in pl.items) {
            val headersObj = JSONObject()
            for ((k, v) in item.httpHeaders) {
                headersObj.put(k, v)
            }
            val intervalsArr = JSONArray()
            for (iv in item.intervals) {
                intervalsArr.put(
                    JSONObject().apply {
                        put("id", iv.id)
                        put("startSec", iv.startSec)
                        put("endSec", iv.endSec)
                        put("category", iv.category.wireName)
                        put("action", iv.action.wireName)
                        put("label", iv.label)
                        put("severity", iv.severity)
                        put("enabled", iv.enabled)
                    }
                )
            }
            itemsArr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("sourceType", item.sourceType.wireName)
                    put("sourceUrl", item.sourceUrl)
                    put("durationSec", item.durationSec)
                    put("thumbnail", item.thumbnail)
                    put("description", item.description)
                    put("sourcePageUrl", item.sourcePageUrl)
                    put("httpHeaders", headersObj)
                    put("intervals", intervalsArr)
                }
            )
        }
        return JSONObject().apply {
            put("id", pl.id)
            put("name", pl.name)
            put("createdAtMs", pl.createdAtMs)
            put("items", itemsArr)
        }
    }

    private fun parsePlaylist(obj: JSONObject): UserPlaylist {
        val itemsArr = obj.optJSONArray("items") ?: JSONArray()
        val items = buildList {
            for (i in 0 until itemsArr.length()) {
                val it = itemsArr.getJSONObject(i)
                val headersObj = it.optJSONObject("httpHeaders")
                val headers = buildMap {
                    if (headersObj != null) {
                        val keys = headersObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            put(k, headersObj.optString(k))
                        }
                    }
                }
                val ivArr = it.optJSONArray("intervals") ?: JSONArray()
                val intervals = buildList {
                    for (j in 0 until ivArr.length()) {
                        val iv = ivArr.getJSONObject(j)
                        add(
                            SkipInterval(
                                id = iv.optString("id", "int_$j"),
                                startSec = iv.optDouble("startSec", 0.0),
                                endSec = iv.optDouble("endSec", 0.0),
                                category = SkipCategory.fromWire(iv.optString("category")),
                                action = SkipAction.fromWire(iv.optString("action")),
                                label = iv.optString("label"),
                                severity = iv.optString("severity", "medium"),
                                enabled = iv.optBoolean("enabled", true),
                            )
                        )
                    }
                }
                add(
                    SafeSkipProfile(
                        id = it.optString("id", "item_$i"),
                        title = it.optString("title", "فيديو محفوظ"),
                        sourceType = SourceType.fromWire(it.optString("sourceType")),
                        sourceUrl = it.optString("sourceUrl"),
                        durationSec = it.optDouble("durationSec", 0.0),
                        thumbnail = it.optString("thumbnail"),
                        description = it.optString("description"),
                        sourcePageUrl = it.optString("sourcePageUrl"),
                        httpHeaders = headers,
                        intervals = intervals,
                    )
                )
            }
        }
        return UserPlaylist(
            id = obj.optString("id", "pl_${System.currentTimeMillis()}"),
            name = obj.optString("name", "قائمة تشغيل"),
            createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
            items = items,
        )
    }
}
