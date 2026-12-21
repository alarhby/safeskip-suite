package app.safeskip.player.xml

import android.util.Xml
import app.safeskip.player.model.SafeSkipProfile
import app.safeskip.player.model.SkipAction
import app.safeskip.player.model.SkipCategory
import app.safeskip.player.model.SkipInterval
import app.safeskip.player.model.SkipSettings
import app.safeskip.player.model.SourceType
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.io.StringReader

/**
 * Native Android XML parser for SafeSkip XML v1.0 profiles.
 * Reads video metadata, playback skip settings, and time intervals.
 */
object SafeSkipXmlParser {

    fun parse(inputStream: InputStream): SafeSkipProfile {
        val xmlText = inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        return parse(xmlText)
    }

    fun parse(xmlText: String): SafeSkipProfile {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(xmlText))

        var videoId = "vid_${System.currentTimeMillis()}"
        var title = "فيديو من ملف XML"
        var sourceType = SourceType.MP4
        var sourceUrl = ""
        var durationSec = 0.0
        var thumbnail = ""
        var description = ""

        var defaultAction = SkipAction.SKIP
        var smoothTransitionMs = 180
        var showSkipNotification = true

        val intervals = mutableListOf<SkipInterval>()

        var inVideo = false
        var inSettings = false
        var inInterval = false

        var curId = ""
        var curEnabled = true
        var curStart = 0.0
        var curEnd = 0.0
        var curCategory = SkipCategory.CUSTOM
        var curAction = SkipAction.SKIP
        var curLabel = ""
        var curSeverity = "medium"

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "video" -> inVideo = true
                        "settings" -> inSettings = true
                        "interval" -> {
                            inInterval = true
                            curId = parser.getAttributeValue(null, "id")
                                ?: "int_${intervals.size + 1}"
                            curEnabled = parser.getAttributeValue(null, "enabled") != "false"
                            curStart = 0.0
                            curEnd = 0.0
                            curCategory = SkipCategory.CUSTOM
                            curAction = defaultAction
                            curLabel = ""
                            curSeverity = "medium"
                        }
                        "id" -> if (inVideo) videoId = readText(parser)
                        "title" -> if (inVideo) title = readText(parser)
                        "source" -> if (inVideo) {
                            sourceType = SourceType.fromWire(parser.getAttributeValue(null, "type"))
                            sourceUrl = readText(parser)
                        }
                        "duration" -> if (inVideo) durationSec = readText(parser).toDoubleOrNull() ?: 0.0
                        "thumbnail" -> if (inVideo) thumbnail = readText(parser)
                        "description" -> if (inVideo) description = readText(parser)
                        "defaultAction" -> if (inSettings) defaultAction = SkipAction.fromWire(readText(parser))
                        "smoothTransitionMs" -> if (inSettings) {
                            smoothTransitionMs = readText(parser).toIntOrNull() ?: 180
                        }
                        "showSkipNotification" -> if (inSettings) {
                            showSkipNotification = readText(parser) != "false"
                        }
                        "start" -> if (inInterval) curStart = readText(parser).toDoubleOrNull() ?: 0.0
                        "end" -> if (inInterval) curEnd = readText(parser).toDoubleOrNull() ?: 0.0
                        "category" -> if (inInterval) curCategory = SkipCategory.fromWire(readText(parser))
                        "action" -> if (inInterval) curAction = SkipAction.fromWire(readText(parser))
                        "label" -> if (inInterval) curLabel = readText(parser)
                        "severity" -> if (inInterval) curSeverity = readText(parser).ifBlank { "medium" }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "video" -> inVideo = false
                        "settings" -> inSettings = false
                        "interval" -> {
                            if (curEnd > curStart) {
                                intervals.add(
                                    SkipInterval(
                                        id = curId,
                                        startSec = curStart,
                                        endSec = curEnd,
                                        category = curCategory,
                                        action = curAction,
                                        label = curLabel.ifBlank { curCategory.labelAr },
                                        severity = curSeverity,
                                        enabled = curEnabled,
                                    )
                                )
                            }
                            inInterval = false
                        }
                    }
                }
            }
            eventType = parser.next()
        }

        return SafeSkipProfile(
            id = videoId,
            title = title,
            sourceType = sourceType,
            sourceUrl = sourceUrl,
            durationSec = durationSec,
            thumbnail = thumbnail,
            description = description,
            settings = SkipSettings(
                defaultAction = defaultAction,
                smoothTransitionMs = smoothTransitionMs,
                showSkipNotification = showSkipNotification,
            ),
            intervals = intervals.sortedBy { it.startSec },
        )
    }

    private fun readText(parser: XmlPullParser): String {
        var result = ""
        if (parser.next() == XmlPullParser.TEXT) {
            result = parser.text?.trim() ?: ""
            parser.nextTag()
        }
        return result
    }
}
