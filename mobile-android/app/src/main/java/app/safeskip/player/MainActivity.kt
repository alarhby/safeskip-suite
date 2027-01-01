package app.safeskip.player

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import app.safeskip.player.cast.SafeSkipCastController
import app.safeskip.player.data.LibraryRepository
import app.safeskip.player.data.PlaylistRepository
import app.safeskip.player.download.DownloadStatus
import app.safeskip.player.download.TurboDownloadManager
import app.safeskip.player.intent.IncomingAction
import app.safeskip.player.intent.IncomingIntentParser
import app.safeskip.player.model.SafeSkipProfile
import app.safeskip.player.model.SourceType
import app.safeskip.player.ui.DownloadsScreen
import app.safeskip.player.ui.LibraryScreen
import app.safeskip.player.ui.PlayerScreen
import app.safeskip.player.ui.SafeSkipBg
import app.safeskip.player.ui.SafeSkipSurface
import app.safeskip.player.ui.SafeSkipTheme
import app.safeskip.player.ui.WebBrowserScreen
import app.safeskip.player.ui.XmlEditorScreen
import app.safeskip.player.xml.SafeSkipXmlParser
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private var inPipModeState = mutableStateOf(false)
    private var incomingActionState = mutableStateOf<IncomingAction?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                SafeSkipTheme {
                    SafeSkipAppRoot(
                        isInPipMode = inPipModeState.value,
                        incomingAction = incomingActionState.value,
                        onIncomingActionConsumed = { incomingActionState.value = null },
                        onEnterPip = { enterSafeSkipPip() },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val parsed = IncomingIntentParser.parse(this, intent)
        if (parsed != null) {
            incomingActionState.value = parsed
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

private enum class HomeTab {
    LIBRARY,
    BROWSER,
    XML_STUDIO,
}

@Composable
private fun SafeSkipAppRoot(
    isInPipMode: Boolean,
    incomingAction: IncomingAction?,
    onIncomingActionConsumed: () -> Unit,
    onEnterPip: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember { LibraryRepository() }
    val playlistRepo = remember { PlaylistRepository(context.applicationContext) }

    // App-wide persistent Google Cast controller & Turbo Multi-Connection Download Manager
    val castController = remember { SafeSkipCastController(context.applicationContext) }
    val castState by castController.state.collectAsState()
    val downloadManager = remember { TurboDownloadManager(context.applicationContext) }
    val downloadTasks by downloadManager.tasks.collectAsState()
    val activeDownloadsCount = downloadTasks.count {
        it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
    }

    DisposableEffect(Unit) {
        onDispose { castController.release() }
    }

    // Background polling loop for live TV timecode, play state, and SafeSkip XML auto-skipping
    LaunchedEffect(castState.isConnected) {
        while (castState.isConnected) {
            castController.pollPlaybackAndAutoSkip(autoSkipEnabled = true)
            delay(350L)
        }
    }

    var selectedTab by remember { mutableStateOf(HomeTab.LIBRARY) }
    var serverUrl by remember { mutableStateOf("http://10.0.2.2:4100") }
    var profiles by remember { mutableStateOf(repository.demoProfiles()) }
    var playlists by remember { mutableStateOf(playlistRepo.loadPlaylists()) }
    var activeProfile by remember { mutableStateOf<SafeSkipProfile?>(null) }
    var studioProfile by remember { mutableStateOf<SafeSkipProfile?>(null) }
    var pendingBrowserUrl by remember { mutableStateOf<String?>(null) }
    var showDownloadsScreen by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(incomingAction?.eventId) {
        when (incomingAction) {
            is IncomingAction.PlayProfile -> {
                showDownloadsScreen = false
                activeProfile = incomingAction.profile
                onIncomingActionConsumed()
            }
            is IncomingAction.OpenInBrowser -> {
                activeProfile = null
                showDownloadsScreen = false
                selectedTab = HomeTab.BROWSER
                pendingBrowserUrl = incomingAction.url
                onIncomingActionConsumed()
            }
            null -> Unit
        }
    }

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

    fun upsertLocalProfile(updated: SafeSkipProfile) {
        profiles = if (profiles.any { it.id == updated.id }) {
            profiles.map { if (it.id == updated.id) updated else it }
        } else {
            listOf(updated) + profiles
        }
    }

    val pickLocalVideoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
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
    if (current != null) {
        BackHandler { activeProfile = null }
        PlayerScreen(
            profile = current,
            serverBaseUrl = serverUrl,
            castController = castController,
            castState = castState,
            playlists = playlists,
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
            onAddToPlaylist = { plId, item ->
                playlists = playlistRepo.addItemToPlaylist(playlists, plId, item)
            },
            onCreatePlaylist = { name ->
                playlists = playlistRepo.createPlaylist(playlists, name)
            },
        )
    } else if (showDownloadsScreen) {
        DownloadsScreen(
            downloadManager = downloadManager,
            onBack = { showDownloadsScreen = false },
            onPlayDownloaded = { localProf ->
                showDownloadsScreen = false
                activeProfile = localProf
            },
            onEditXmlDownloaded = { localProf ->
                showDownloadsScreen = false
                studioProfile = localProf
                selectedTab = HomeTab.XML_STUDIO
            },
            onCastDownloaded = { localProf ->
                castController.castOrQueueProfile(localProf)
                showDownloadsScreen = false
                activeProfile = localProf
            },
        )
    } else {
        Scaffold(
            containerColor = SafeSkipBg,
            bottomBar = {
                NavigationBar(containerColor = SafeSkipSurface) {
                    NavigationBarItem(
                        selected = selectedTab == HomeTab.LIBRARY,
                        onClick = { selectedTab = HomeTab.LIBRARY },
                        icon = { Icon(Icons.Default.VideoLibrary, contentDescription = null) },
                        label = { Text("المكتبة والقوائم") },
                    )
                    NavigationBarItem(
                        selected = selectedTab == HomeTab.BROWSER,
                        onClick = { selectedTab = HomeTab.BROWSER },
                        icon = { Icon(Icons.Default.Public, contentDescription = null) },
                        label = { Text("متصفح الويب") },
                    )
                    NavigationBarItem(
                        selected = selectedTab == HomeTab.XML_STUDIO,
                        onClick = { selectedTab = HomeTab.XML_STUDIO },
                        icon = { Icon(Icons.Default.ContentCut, contentDescription = null) },
                        label = { Text("استوديو XML") },
                    )
                }
            },
        ) { innerPadding ->
            Box(modifier = Modifier.padding(innerPadding)) {
                when (selectedTab) {
                    HomeTab.LIBRARY -> {
                        LibraryScreen(
                            profiles = profiles,
                            playlists = playlists,
                            castState = castState,
                            serverUrl = serverUrl,
                            isLoading = isLoading,
                            statusMessage = statusMessage,
                            onServerUrlChange = { serverUrl = it },
                            onSyncLibrary = { syncLibrary() },
                            onOpenProfile = { activeProfile = it },
                            onEditXml = { prof ->
                                studioProfile = prof
                                selectedTab = HomeTab.XML_STUDIO
                            },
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
                            onCreatePlaylist = { name ->
                                playlists = playlistRepo.createPlaylist(playlists, name)
                            },
                            onDeletePlaylist = { plId ->
                                playlists = playlistRepo.deletePlaylist(playlists, plId)
                            },
                            onRemoveFromPlaylist = { plId, itemId ->
                                playlists = playlistRepo.removeItemFromPlaylist(playlists, plId, itemId)
                            },
                        )
                    }
                    HomeTab.BROWSER -> {
                        WebBrowserScreen(
                            playlists = playlists,
                            castController = castController,
                            castState = castState,
                            activeDownloadsCount = activeDownloadsCount,
                            externalUrlToOpen = pendingBrowserUrl,
                            onExternalUrlConsumed = { pendingBrowserUrl = null },
                            onPlayExtracted = { extracted ->
                                activeProfile = extracted
                            },
                            onOpenInXmlStudio = { extracted ->
                                studioProfile = extracted
                                selectedTab = HomeTab.XML_STUDIO
                            },
                            onAddToPlaylist = { plId, item ->
                                playlists = playlistRepo.addItemToPlaylist(playlists, plId, item)
                            },
                            onCreatePlaylist = { name ->
                                playlists = playlistRepo.createPlaylist(playlists, name)
                            },
                            onDownloadVideo = { vid ->
                                downloadManager.enqueueDownload(
                                    title = vid.pageTitle.ifBlank { vid.host },
                                    url = vid.url,
                                    sourceType = vid.sourceType,
                                    headers = vid.headers,
                                    qualityLabel = vid.qualityLabel,
                                )
                            },
                            onOpenDownloads = {
                                showDownloadsScreen = true
                            },
                        )
                    }
                    HomeTab.XML_STUDIO -> {
                        XmlEditorScreen(
                            initialProfile = studioProfile,
                            serverBaseUrl = serverUrl,
                            onTestInPlayer = { edited ->
                                studioProfile = edited
                                activeProfile = edited
                            },
                            onSaveToLocalLibrary = { edited ->
                                studioProfile = edited
                                upsertLocalProfile(edited)
                            },
                        )
                    }
                }
            }
        }
    }
}
