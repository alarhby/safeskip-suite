package app.safeskip.player

import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import app.safeskip.player.data.LibraryRepository
import app.safeskip.player.model.SafeSkipProfile
import app.safeskip.player.model.SourceType
import app.safeskip.player.ui.LibraryScreen
import app.safeskip.player.ui.PlayerScreen
import app.safeskip.player.ui.SafeSkipTheme
import app.safeskip.player.xml.SafeSkipXmlParser
import kotlinx.coroutines.launch

/**
 * Extends AppCompatActivity (FragmentActivity) to support Google Cast MediaRouteButton
 * dialogs and native Android Picture-in-Picture mode.
 */
class MainActivity : AppCompatActivity() {

    private var inPipModeState = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                SafeSkipTheme {
                    SafeSkipAppRoot(
                        isInPipMode = inPipModeState.value,
                        onEnterPip = { enterSafeSkipPip() },
                    )
                }
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPipModeState.value = isInPictureInPictureMode
    }

    private fun enterSafeSkipPip() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            runCatching { enterPictureInPictureMode(params) }
        }
    }
}

@Composable
private fun SafeSkipAppRoot(
    isInPipMode: Boolean,
    onEnterPip: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember { LibraryRepository() }

    var serverUrl by remember { mutableStateOf("http://10.0.2.2:4100") }
    var profiles by remember { mutableStateOf(repository.demoProfiles()) }
    var activeProfile by remember { mutableStateOf<SafeSkipProfile?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    fun syncLibrary() {
        scope.launch {
            isLoading = true
            val result = repository.fetchLibrary(serverUrl)
            isLoading = false
            result.onSuccess { list ->
                profiles = list
                statusMessage = "تمت مزامنة ${list.size} فيديو مع مكتبة الويب."
            }.onFailure {
                statusMessage = "تم تحميل المكتبة المحلية الافتراضية (خادم الويب غير متصل)."
            }
        }
    }

    val pickLocalVideoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            activeProfile = SafeSkipProfile(
                id = "local_${System.currentTimeMillis()}",
                title = uri.lastPathSegment?.substringAfterLast('/') ?: "فيديو محلي",
                sourceType = SourceType.LOCAL,
                sourceUrl = uri.toString(),
                intervals = emptyList(),
            )
        }
    }

    val pickXmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val parsed = SafeSkipXmlParser.parse(stream)
                    val current = activeProfile
                    activeProfile = if (current != null && parsed.sourceUrl.isBlank()) {
                        current.copy(settings = parsed.settings, intervals = parsed.intervals)
                    } else if (current != null && current.sourceType == SourceType.LOCAL) {
                        current.copy(settings = parsed.settings, intervals = parsed.intervals)
                    } else {
                        parsed
                    }
                    statusMessage = "تم تحميل ${parsed.intervals.size} فترة تخطي من ملف XML."
                }
            } catch (e: Exception) {
                statusMessage = "تعذّر قراءة ملف XML: ${e.localizedMessage}"
            }
        }
    }

    val current = activeProfile
    if (current == null) {
        LibraryScreen(
            profiles = profiles,
            serverUrl = serverUrl,
            isLoading = isLoading,
            statusMessage = statusMessage,
            onServerUrlChange = { serverUrl = it },
            onSyncLibrary = { syncLibrary() },
            onOpenProfile = { activeProfile = it },
            onPickLocalVideo = { pickLocalVideoLauncher.launch(arrayOf("video/*")) },
            onPickXmlFile = { pickXmlLauncher.launch(arrayOf("text/xml", "application/xml", "*/*")) },
            onOpenDirectUrl = { url, title ->
                activeProfile = SafeSkipProfile(
                    id = "url_${System.currentTimeMillis()}",
                    title = title.ifBlank { "بث مباشر" },
                    sourceType = SourceType.MP4,
                    sourceUrl = url,
                    intervals = emptyList(),
                )
            },
        )
    } else {
        PlayerScreen(
            profile = current,
            serverBaseUrl = serverUrl,
            isInPipMode = isInPipMode,
            onEnterPip = onEnterPip,
            onBack = { activeProfile = null },
            onLoadXmlForCurrentVideo = {
                pickXmlLauncher.launch(arrayOf("text/xml", "application/xml", "*/*"))
            },
            onToggleInterval = { intervalId ->
                activeProfile = current.copy(
                    intervals = current.intervals.map { iv ->
                        if (iv.id == intervalId) iv.copy(enabled = !iv.enabled) else iv
                    },
                )
            },
        )
    }
}
