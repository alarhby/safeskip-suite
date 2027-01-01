package app.safeskip.player.intent

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import app.safeskip.player.mega.MegaNzResolver
import app.safeskip.player.model.SafeSkipProfile
import app.safeskip.player.model.SourceType
import app.safeskip.player.xml.SafeSkipXmlParser
import java.net.URLDecoder

sealed class IncomingAction(val eventId: Long = System.nanoTime()) {
    data class PlayProfile(val profile: SafeSkipProfile) : IncomingAction()
    data class OpenInBrowser(val url: String) : IncomingAction()
}

/**
 * Parses incoming Android VIEW / SEND / SEND_MULTIPLE intents from Gallery, File Managers,
 * Browsers, Telegram/WhatsApp, and external-player callers (MX Player / ASD Player / VLC extras).
 */
object IncomingIntentParser {

    private val urlRegex = Regex("""(?:https?|rtsp|rtmps?|mms|mmsh)://[^\s"'<>]+""", RegexOption.IGNORE_CASE)

    private val directMediaExtensions = listOf(
        ".mp4", ".m4v", ".mkv", ".webm", ".avi", ".mov", ".flv", ".wmv", ".3gp",
        ".ts", ".m2ts", ".mts", ".m3u8", ".m3u", ".mpd",
        ".mp3", ".m4a", ".aac", ".ogg", ".opus", ".flac", ".wav",
    )

    fun parse(context: Context, intent: Intent?): IncomingAction? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_VIEW -> handleViewIntent(context, intent)
            Intent.ACTION_SEND -> handleSendIntent(context, intent)
            Intent.ACTION_SEND_MULTIPLE -> handleSendMultipleIntent(context, intent)
            else -> null
        }
    }

    private fun handleViewIntent(context: Context, intent: Intent): IncomingAction? {
        val rawUri = intent.data ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            ?: return null
        val mime = intent.type?.lowercase().orEmpty()

        // 1. Check if this is a SafeSkip XML file opened directly
        val displayName = resolveDisplayName(context, rawUri)
        if (mime == "text/xml" || mime == "application/xml" || displayName.endsWith(".xml", ignoreCase = true)) {
            runCatching {
                context.contentResolver.openInputStream(rawUri)?.use { stream ->
                    val parsed = SafeSkipXmlParser.parse(stream)
                    return IncomingAction.PlayProfile(parsed)
                }
            }
        }

        // 2. Unwrap custom external-player deep-link schemes (safeskip://, asdplayer://, mxplayer://, vlc://)
        val effectiveUri = unwrapCustomScheme(rawUri)
        val urlString = effectiveUri.toString()
        val scheme = effectiveUri.scheme?.lowercase().orEmpty()

        // 3. Extract MX Player / ASD Player / VLC standard extras (title, HTTP headers, etc.)
        val headers = extractHttpHeaders(intent)
        val extraTitle = intent.getStringExtra("title")
            ?: intent.getStringExtra(Intent.EXTRA_TITLE)
            ?: intent.getStringExtra("name")
            ?: intent.getStringExtra("filename")
        val title = extraTitle?.takeIf { it.isNotBlank() }
            ?: displayName.takeIf { it.isNotBlank() }
            ?: inferTitleFromUri(effectiveUri)

        // 4. Local content:// or file:// media
        if (scheme == "content" || scheme == "file") {
            if (scheme == "content") {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        effectiveUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
            }
            return IncomingAction.PlayProfile(
                SafeSkipProfile(
                    id = "ext_local_${System.currentTimeMillis()}",
                    title = title,
                    sourceType = SourceType.LOCAL,
                    sourceUrl = urlString,
                    intervals = emptyList(),
                ),
            )
        }

        // 5. Network media / stream URL
        val sourceType = detectNetworkSourceType(urlString, mime)
        return IncomingAction.PlayProfile(
            SafeSkipProfile(
                id = "ext_net_${System.currentTimeMillis()}",
                title = title,
                sourceType = sourceType,
                sourceUrl = urlString,
                intervals = emptyList(),
                httpHeaders = headers,
                sourcePageUrl = headers["Referer"] ?: headers["referer"].orEmpty(),
            ),
        )
    }

    private fun handleSendIntent(context: Context, intent: Intent): IncomingAction? {
        // Case A: Shared media file (Gallery, Telegram, WhatsApp, Files)
        val streamUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        } ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri

        if (streamUri != null) {
            val title = intent.getStringExtra(Intent.EXTRA_TITLE)
                ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
                ?: resolveDisplayName(context, streamUri).ifBlank { inferTitleFromUri(streamUri) }
            return IncomingAction.PlayProfile(
                SafeSkipProfile(
                    id = "share_file_${System.currentTimeMillis()}",
                    title = title,
                    sourceType = SourceType.LOCAL,
                    sourceUrl = streamUri.toString(),
                    intervals = emptyList(),
                ),
            )
        }

        // Case B: Shared URL / text (Browser, Telegram, YouTube, Anime apps)
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (sharedText.isBlank()) return null

        val extractedUrl = urlRegex.find(sharedText)?.value ?: return null
        val sharedTitle = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.takeIf { it.isNotBlank() }
            ?: intent.getStringExtra(Intent.EXTRA_TITLE)?.takeIf { it.isNotBlank() }
            ?: inferTitleFromUri(Uri.parse(extractedUrl))

        return if (isLikelyDirectMediaUrl(extractedUrl)) {
            IncomingAction.PlayProfile(
                SafeSkipProfile(
                    id = "share_url_${System.currentTimeMillis()}",
                    title = sharedTitle,
                    sourceType = detectNetworkSourceType(extractedUrl, intent.type.orEmpty()),
                    sourceUrl = extractedUrl,
                    intervals = emptyList(),
                    httpHeaders = extractHttpHeaders(intent),
                ),
            )
        } else {
            // Webpage link (e.g. Anime4Up, Fushaar, etc.) -> open inside SafeSkip ad-blocked browser!
            IncomingAction.OpenInBrowser(extractedUrl)
        }
    }

    private fun handleSendMultipleIntent(context: Context, intent: Intent): IncomingAction? {
        val uris: List<Uri> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        }
        val firstUri = uris.firstOrNull()
            ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            ?: return null

        val title = resolveDisplayName(context, firstUri).ifBlank { inferTitleFromUri(firstUri) }
        return IncomingAction.PlayProfile(
            SafeSkipProfile(
                id = "share_multi_${System.currentTimeMillis()}",
                title = title,
                sourceType = SourceType.LOCAL,
                sourceUrl = firstUri.toString(),
                intervals = emptyList(),
            ),
        )
    }

    private fun unwrapCustomScheme(uri: Uri): Uri {
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme !in setOf("safeskip", "asdplayer", "mxplayer", "vlc")) return uri

        // Query parameter style: asdplayer://play?url=https%3A%2F%2F...
        val queryUrl = uri.getQueryParameter("url")
            ?: uri.getQueryParameter("src")
            ?: uri.getQueryParameter("video")
        if (!queryUrl.isNullOrBlank()) {
            return Uri.parse(queryUrl)
        }

        // Prefix style: vlc://https://example.com/video.mp4
        val raw = uri.toString()
        val stripped = raw.substringAfter("://", "")
        if (stripped.startsWith("http://", ignoreCase = true) ||
            stripped.startsWith("https://", ignoreCase = true) ||
            stripped.startsWith("rtsp://", ignoreCase = true) ||
            stripped.startsWith("rtmp://", ignoreCase = true)
        ) {
            return Uri.parse(stripped)
        }
        return uri
    }

    /**
     * Extracts HTTP headers from MX Player, ASD Player, VLC, and generic Android streaming intents.
     */
    private fun extractHttpHeaders(intent: Intent): Map<String, String> {
        val result = linkedMapOf<String, String>()

        // 1. MX Player / ASD Player standard: String[] alternating [key1, val1, key2, val2]
        intent.getStringArrayExtra("headers")?.let { arr ->
            var i = 0
            while (i + 1 < arr.size) {
                val k = arr[i]?.trim().orEmpty()
                val v = arr[i + 1]?.trim().orEmpty()
                if (k.isNotEmpty() && v.isNotEmpty()) result[k] = v
                i += 2
            }
        }

        // 2. Bundle-based headers (extra_headers / headers / HTTP_HEADERS)
        val bundleKeys = listOf("headers", "extra_headers", "android.media.intent.extra.HTTP_HEADERS")
        for (bKey in bundleKeys) {
            val bundle: Bundle? = intent.getBundleExtra(bKey)
            if (bundle != null) {
                for (key in bundle.keySet()) {
                    val value = bundle.getString(key)?.trim()
                    if (!value.isNullOrEmpty()) result[key] = value
                }
            }
        }

        // 3. Individual common header extras
        intent.getStringExtra("referer")?.takeIf { it.isNotBlank() }?.let { result.putIfAbsent("Referer", it) }
        intent.getStringExtra("Referer")?.takeIf { it.isNotBlank() }?.let { result.putIfAbsent("Referer", it) }
        intent.getStringExtra("user_agent")?.takeIf { it.isNotBlank() }?.let { result.putIfAbsent("User-Agent", it) }
        intent.getStringExtra("User-Agent")?.takeIf { it.isNotBlank() }?.let { result.putIfAbsent("User-Agent", it) }
        intent.getStringExtra("cookie")?.takeIf { it.isNotBlank() }?.let { result.putIfAbsent("Cookie", it) }
        intent.getStringExtra("Cookie")?.takeIf { it.isNotBlank() }?.let { result.putIfAbsent("Cookie", it) }
        intent.getStringExtra("origin")?.takeIf { it.isNotBlank() }?.let { result.putIfAbsent("Origin", it) }

        return result
    }

    private fun detectNetworkSourceType(url: String, mime: String): SourceType {
        val lowerUrl = url.lowercase()
        val lowerMime = mime.lowercase()
        return when {
            lowerUrl.contains(".m3u8") || lowerMime.contains("mpegurl") -> SourceType.HLS
            else -> SourceType.MP4
        }
    }

    private fun isLikelyDirectMediaUrl(url: String): Boolean {
        val lower = url.lowercase()
        if (lower.startsWith("rtsp://") || lower.startsWith("rtmp://") || lower.startsWith("rtmps://") ||
            lower.startsWith("mms://") || lower.startsWith("mmsh://")
        ) {
            return true
        }
        if (MegaNzResolver.isMegaFileUrl(url)) return true
        val pathOnly = lower.substringBefore('?').substringBefore('#')
        return directMediaExtensions.any { pathOnly.endsWith(it) } ||
            lower.contains(".m3u8") ||
            lower.contains(".mp4") ||
            lower.contains(".mpd")
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        if (uri.scheme == "content") {
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = cursor.getString(idx)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
            }
        }
        return ""
    }

    private fun inferTitleFromUri(uri: Uri): String {
        val rawSeg = uri.lastPathSegment?.substringAfterLast('/')?.substringBefore('?').orEmpty()
        val decoded = runCatching { URLDecoder.decode(rawSeg, "UTF-8") }.getOrDefault(rawSeg)
        return decoded.ifBlank { uri.host ?: "فيديو خارجي" }
    }
}
