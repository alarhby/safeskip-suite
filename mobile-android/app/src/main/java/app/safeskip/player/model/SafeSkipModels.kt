package app.safeskip.player.model

enum class SourceType(val wireName: String, val labelAr: String) {
    MP4("mp4", "رابط MP4 مباشر"),
    HLS("hls", "بث HLS (.m3u8)"),
    YOUTUBE("youtube", "YouTube"),
    VIMEO("vimeo", "Vimeo"),
    GDRIVE("gdrive", "Google Drive"),
    DROPBOX("dropbox", "Dropbox"),
    LOCAL("local", "ملف محلي");

    companion object {
        fun fromWire(value: String?): SourceType =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: MP4
    }
}

enum class SkipCategory(val wireName: String, val labelAr: String, val colorHex: Long) {
    AD("ad", "إعلان", 0xFFF59E0B),
    SENSITIVE("sensitive", "مشهد حساس", 0xFFEF4444),
    VIOLENCE("violence", "عنف", 0xFFDC2626),
    PROFANITY("profanity", "ألفاظ غير لائقة", 0xFFF97316),
    INTRO("intro", "مقدمة", 0xFF14B8A6),
    OUTRO("outro", "خاتمة", 0xFF0EA5E9),
    CUSTOM("custom", "مخصص", 0xFFA3A3A3);

    companion object {
        fun fromWire(value: String?): SkipCategory =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: CUSTOM
    }
}

enum class SkipAction(val wireName: String, val labelAr: String) {
    SKIP("skip", "تخطي تلقائي"),
    MUTE("mute", "كتم الصوت"),
    BLUR("blur", "تمويه بصري");

    companion object {
        fun fromWire(value: String?): SkipAction =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: SKIP
    }
}

data class SkipInterval(
    val id: String,
    val startSec: Double,
    val endSec: Double,
    val category: SkipCategory,
    val action: SkipAction,
    val label: String,
    val severity: String = "medium",
    val enabled: Boolean = true,
) {
    val startMs: Long get() = (startSec * 1000.0).toLong()
    val endMs: Long get() = (endSec * 1000.0).toLong()
}

data class SkipSettings(
    val defaultAction: SkipAction = SkipAction.SKIP,
    val smoothTransitionMs: Int = 180,
    val showSkipNotification: Boolean = true,
)

data class SafeSkipProfile(
    val id: String,
    val title: String,
    val sourceType: SourceType,
    val sourceUrl: String,
    val durationSec: Double = 0.0,
    val thumbnail: String = "",
    val description: String = "",
    val settings: SkipSettings = SkipSettings(),
    val intervals: List<SkipInterval> = emptyList(),
    val httpHeaders: Map<String, String> = emptyMap(),
    val sourcePageUrl: String = "",
)

data class UserPlaylist(
    val id: String,
    val name: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val items: List<SafeSkipProfile> = emptyList(),
)

fun formatTimecodeMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0) {
        "%02d:%02d:%02d".format(hrs, mins, secs)
    } else {
        "%02d:%02d".format(mins, secs)
    }
}
