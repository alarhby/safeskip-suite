package app.safeskip.player.data

import app.safeskip.player.model.SafeSkipProfile
import app.safeskip.player.model.SkipAction
import app.safeskip.player.model.SkipCategory
import app.safeskip.player.model.SkipInterval
import app.safeskip.player.model.SourceType
import app.safeskip.player.xml.SafeSkipXmlParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Fetches the Video Library and SafeSkip XML profiles from the Web App's REST API,
 * with built-in offline demo profiles when the local server is unreachable.
 */
class LibraryRepository {

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    suspend fun fetchLibrary(serverBaseUrl: String): Result<List<SafeSkipProfile>> =
        withContext(Dispatchers.IO) {
            val base = serverBaseUrl.trim().trimEnd('/')
            if (base.isEmpty()) {
                return@withContext Result.success(demoProfiles())
            }
            try {
                val request = Request.Builder().url("$base/api/library").build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(Exception("HTTP ${response.code}"))
                    }
                    val body = response.body?.string().orEmpty()
                    val root = JSONObject(body)
                    val arr = root.optJSONArray("items")
                    val list = mutableListOf<SafeSkipProfile>()
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val obj = arr.getJSONObject(i)
                            val id = obj.optString("id")
                            // Fetch official XML from /api/library/:id/xml to guarantee single source of truth
                            val xmlResult = fetchXmlProfile(base, id)
                            if (xmlResult != null) {
                                list.add(xmlResult)
                            }
                        }
                    }
                    Result.success(if (list.isEmpty()) demoProfiles() else list)
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private fun fetchXmlProfile(baseUrl: String, videoId: String): SafeSkipProfile? {
        return try {
            val req = Request.Builder().url("$baseUrl/api/library/$videoId/xml").build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return null
                val xml = res.body?.string() ?: return null
                SafeSkipXmlParser.parse(xml)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun demoProfiles(): List<SafeSkipProfile> = listOf(
        SafeSkipProfile(
            id = "vid_bbb_001",
            title = "Big Buck Bunny — عرض تجريبي للتخطي التلقائي",
            sourceType = SourceType.MP4,
            sourceUrl = "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4",
            durationSec = 596.47,
            description = "فيلم تجريبي مع فترات تخطي وتمويه وكتم صوت جاهزة للاختبار.",
            intervals = listOf(
                SkipInterval("int_1", 5.0, 18.5, SkipCategory.INTRO, SkipAction.SKIP, "مقدمة الشارة الافتتاحية"),
                SkipInterval("int_2", 35.0, 48.0, SkipCategory.AD, SkipAction.SKIP, "فاصل إعلاني تجريبي"),
                SkipInterval("int_3", 75.0, 86.0, SkipCategory.SENSITIVE, SkipAction.BLUR, "مشهد يتطلب تمويه بصري"),
                SkipInterval("int_4", 110.0, 118.0, SkipCategory.PROFANITY, SkipAction.MUTE, "مقطع صوتي مكتوم تلقائياً"),
            ),
        ),
        SafeSkipProfile(
            id = "vid_hls_003",
            title = "بث HLS متكيف (.m3u8) — اختبار البث السحابي",
            sourceType = SourceType.HLS,
            sourceUrl = "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8",
            durationSec = 634.0,
            description = "بث HLS سحابي يعمل مباشرة على Media3 ExoPlayer مع تخطي الإعلانات.",
            intervals = listOf(
                SkipInterval("int_hls_1", 8.0, 20.0, SkipCategory.AD, SkipAction.SKIP, "إعلان بداية البث"),
            ),
        ),
    )
}
