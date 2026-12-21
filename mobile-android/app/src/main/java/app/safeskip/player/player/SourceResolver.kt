package app.safeskip.player.player

import app.safeskip.player.model.SourceType

data class ResolvedMediaSource(
    val sourceType: SourceType,
    val playableUrl: String,
    val isWebEmbed: Boolean = false,
)

/**
 * Resolves local content:// URIs, direct MP4/HLS streams, Google Drive, Dropbox,
 * YouTube, and Vimeo URLs into playable URIs for Media3 ExoPlayer or WebView embed.
 */
object SourceResolver {

    private val youtubeRegex =
        Regex("""(?:youtube\.com/watch\?v=|youtu\.be/|youtube\.com/embed/|youtube\.com/shorts/)([a-zA-Z0-9_-]{11})""")
    private val vimeoRegex = Regex("""vimeo\.com/(?:video/)?(\d+)""")
    private val gdriveRegex =
        Regex("""drive\.google\.com/(?:file/d/|open\?id=|uc\?.*id=)([a-zA-Z0-9_-]+)""")

    fun resolve(rawUrl: String, serverBaseUrl: String = "", hint: SourceType? = null): ResolvedMediaSource {
        val url = rawUrl.trim()

        if (url.startsWith("content://") || url.startsWith("file://") || hint == SourceType.LOCAL) {
            return ResolvedMediaSource(SourceType.LOCAL, url, isWebEmbed = false)
        }

        // Relative stream URL from SafeSkip Web Library server (e.g., /api/stream/...)
        if (url.startsWith("/") && serverBaseUrl.isNotBlank()) {
            val normalizedBase = serverBaseUrl.trimEnd('/')
            return ResolvedMediaSource(SourceType.MP4, "$normalizedBase$url", isWebEmbed = false)
        }

        youtubeRegex.find(url)?.groupValues?.getOrNull(1)?.let { ytId ->
            return ResolvedMediaSource(
                sourceType = SourceType.YOUTUBE,
                playableUrl = "https://www.youtube.com/embed/$ytId?enablejsapi=1&playsinline=1&rel=0",
                isWebEmbed = true,
            )
        }

        vimeoRegex.find(url)?.groupValues?.getOrNull(1)?.let { vimeoId ->
            return ResolvedMediaSource(
                sourceType = SourceType.VIMEO,
                playableUrl = "https://player.vimeo.com/video/$vimeoId",
                isWebEmbed = true,
            )
        }

        gdriveRegex.find(url)?.groupValues?.getOrNull(1)?.let { fileId ->
            return ResolvedMediaSource(
                sourceType = SourceType.GDRIVE,
                playableUrl = "https://drive.google.com/uc?export=download&id=$fileId",
                isWebEmbed = false,
            )
        }

        if (url.contains("dropbox.com")) {
            val stripped = url.replace(Regex("""[?&]dl=0"""), "")
            val direct = if (stripped.contains("?")) "$stripped&raw=1" else "$stripped?raw=1"
            return ResolvedMediaSource(SourceType.DROPBOX, direct, isWebEmbed = false)
        }

        if (hint == SourceType.HLS || url.contains(".m3u8", ignoreCase = true)) {
            return ResolvedMediaSource(SourceType.HLS, url, isWebEmbed = false)
        }

        return ResolvedMediaSource(hint ?: SourceType.MP4, url, isWebEmbed = false)
    }
}
