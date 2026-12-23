package app.lyra.music

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Build
import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.lyra.music.ui.shell.LyraAppShell
import app.lyra.music.data.model.Song
import app.lyra.music.data.Music
import app.lyra.music.data.LocalLibrary
import app.lyra.music.data.preferences.AppSettings
import app.lyra.music.data.secrets.MidnightSessionController
import app.lyra.music.data.secrets.MidnightSessionState
import app.lyra.music.data.secrets.MidnightTimeWindow
import app.lyra.music.ui.components.subcomps.LocalTrackQuality
import app.lyra.music.ui.screens.settings.collectSelectedAsState
import app.lyra.music.ui.theme.LocalExitMidnightMode
import app.lyra.music.ui.theme.LocalShowScrollbar
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.ui.theme.resolveLyraThemePreset
import app.lyra.music.utils.AppLocales

class MainActivity : ComponentActivity() {
    private val pendingSharedLink = MutableStateFlow<String?>(null)
    private var skipNextForegroundSync = false

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLocales.wrap(newBase))

    override fun onStart() {
        super.onStart()
        if (skipNextForegroundSync) {
            skipNextForegroundSync = false
        } else {
            (application as? LyraApplication)?.jamSession?.onAppForegrounded()
            app.lyra.music.update.AppUpdater.get(this).check()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_CONFIG_RECREATION, isChangingConfigurations)
    }

    /**
     * Hands straight off to LYRA's single unified launch experience (logo + tagline) without a
     * separate logo-only system splash pause or fade.
     */
    private fun configureLyraLaunchWindow() {
        val launchColor = if (MidnightTimeWindow.isActiveNow()) 0xFF07111F.toInt() else 0xFF08090F.toInt()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            window.decorView.post {
                window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(launchColor))
            }
            return
        }
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(launchColor))
        splashScreen.setOnExitAnimationListener { view ->
            view.remove()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        skipNextForegroundSync = savedInstanceState?.getBoolean(KEY_CONFIG_RECREATION) == true
        pendingSharedLink.value = sharedSpotifyLink(intent)
        enableEdgeToEdge()
        configureLyraLaunchWindow()
        val isColdStart = savedInstanceState == null
        setContent {
            val model: LyraModel = viewModel()
            val sharedLink by pendingSharedLink.collectAsStateWithLifecycle()
            var downloadChoiceItem by remember(model) { mutableStateOf<Music?>(null) }
            val downloadFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folderUri: Uri? ->
                val item = model.ui.pendingFolderExportItem
                model.ui.pendingFolderExportItem = null
                if (folderUri != null) {
                    val persisted = runCatching {
                        contentResolver.takePersistableUriPermission(
                            folderUri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                        )
                    }.isSuccess || runCatching {
                        contentResolver.takePersistableUriPermission(
                            folderUri,
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                        )
                    }.isSuccess
                    if (persisted) {
                        model.ui.rememberDownloadFolder(folderUri)
                        if (item != null) {
                            model.ui.exportItemToFolder(item, folderUri)
                        } else {
                            model.ui.sendToast(getString(R.string.download_folder_saved))
                        }
                    } else if (item != null) {
                        // Even if OEM document provider forbids persistable grants, the one-shot URI is still writable.
                        model.ui.exportItemToFolder(item, folderUri)
                    } else {
                        model.ui.sendToast(getString(R.string.download_folder_permission_error))
                    }
                }
            }
            LaunchedEffect(model) {
                launch {
                    model.ui.downloadDestinationRequests.collect { item -> downloadChoiceItem = item }
                }
                launch {
                    model.ui.downloadFolderSelectionRequests.collect {
                        downloadFolderPicker.launch(model.ui.downloadFolderUri.value)
                    }
                }
            }
            val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
            // Asked once, at first launch, so local files are in the library right away.
            val media = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (granted) model.refreshLocalTracks()
            }
            LaunchedEffect(Unit) {
                val shouldAskMedia = withContext(Dispatchers.IO) {
                    val preferences = getSharedPreferences("first_launch", MODE_PRIVATE)
                    val firstTime = !preferences.getBoolean("media_requested", false)
                    if (firstTime) {
                        preferences.edit().putBoolean("media_requested", true).apply()
                    }
                    firstTime && ContextCompat.checkSelfPermission(this@MainActivity, LocalLibrary.PERMISSION) != PackageManager.PERMISSION_GRANTED
                }
                if (shouldAskMedia) {
                    media.launch(LocalLibrary.PERMISSION)
                }
            }
            LaunchedEffect(Unit) {
                val shouldAskNotifications = withContext(Dispatchers.IO) {
                    if (Build.VERSION.SDK_INT < 33) {
                        false
                    } else if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                        false
                    } else {
                        val preferences = getSharedPreferences("download_notifications", MODE_PRIVATE)
                        val firstTime = !preferences.getBoolean("requested", false)
                        if (firstTime) preferences.edit().putBoolean("requested", true).apply()
                        firstTime
                    }
                }
                if (shouldAskNotifications) {
                    notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            DownloadNotificationPermissionEffect(
                model = model,
                onRequestNotifications = { notifications.launch(Manifest.permission.POST_NOTIFICATIONS) },
            )
            val themeMode by model.ui.settings.collectSelectedAsState { it.themeMode }
            val themePreset = resolveLyraThemePreset(themeMode, isSystemInDarkTheme())
            val midnightController = rememberSaveable(
                saver = listSaver<MidnightSessionController, Boolean>(
                    save = {
                        val s = it.state
                        listOf(
                            s.showIntro,
                            s.isThemeActive,
                            s.welcomeShownThisLaunch,
                            s.exitedManuallyThisWindow,
                        )
                    },
                    restore = { saved ->
                        MidnightSessionController(initialMidnightWindowActive = false).apply {
                            restore(
                                MidnightSessionState(
                                    showIntro = saved[0],
                                    isThemeActive = saved[1],
                                    welcomeShownThisLaunch = saved[2],
                                    exitedManuallyThisWindow = saved[3],
                                ),
                            )
                        }
                    },
                ),
            ) {
                MidnightSessionController(MidnightTimeWindow.isActiveNow())
            }
            var midnightState by remember(midnightController) { mutableStateOf(midnightController.state) }
            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(midnightController, lifecycleOwner) {
                fun syncMidnightWindow() {
                    midnightController.onTimeWindowChanged(MidnightTimeWindow.isActiveNow())
                    midnightState = midnightController.state
                }
                val timeReceiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        syncMidnightWindow()
                    }
                }
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_TIME_TICK)
                    addAction(Intent.ACTION_TIME_CHANGED)
                    addAction(Intent.ACTION_TIMEZONE_CHANGED)
                }
                registerReceiver(timeReceiver, filter)
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        syncMidnightWindow()
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    unregisterReceiver(timeReceiver)
                    lifecycleOwner.lifecycle.removeObserver(observer)
                }
            }
            LyraTheme(
                themePreset = themePreset,
                isMidnightActive = midnightState.isThemeActive || midnightState.showIntro,
            ) {
                CompositionLocalProvider(
                    LocalExitMidnightMode provides {
                        midnightController.onExitMidnightTheme()
                        midnightState = midnightController.state
                    },
                ) {
                    LyraRootCompositionLocals(model = model) {
                        LyraAppShell(
                            model = model,
                            animateLaunchVeil = isColdStart && !midnightState.welcomeShownThisLaunch,
                            showMidnightWelcome = midnightState.showIntro,
                            onContinueMidnight = {
                                midnightController.onContinueFromWelcome()
                                midnightState = midnightController.state
                            },
                            onDismissMidnightWelcome = {
                                midnightController.onDismissIntroWithoutEntering()
                                midnightState = midnightController.state
                            },
                            pendingSharedLink = sharedLink,
                            onSharedLinkHandled = { pendingSharedLink.value = null },
                        )
                        app.lyra.music.ui.update.UpdatePrompt()
                        downloadChoiceItem?.let { item ->
                            val savedDownloadFolder by model.ui.downloadFolderUri.collectAsStateWithLifecycle()
                            AlertDialog(
                                onDismissRequest = { downloadChoiceItem = null },
                                title = { Text(getString(R.string.download_choice_title)) },
                                text = {
                                    androidx.compose.foundation.layout.Column {
                                        Text(getString(R.string.download_choice_body))
                                        if (savedDownloadFolder != null) {
                                            TextButton(
                                                onClick = {
                                                    model.ui.pendingFolderExportItem = item
                                                    downloadChoiceItem = null
                                                    downloadFolderPicker.launch(savedDownloadFolder)
                                                },
                                            ) {
                                                Text(getString(R.string.download_change_phone_folder))
                                            }
                                        }
                                    }
                                },
                                confirmButton = {
                                    TextButton(onClick = {
                                        downloadChoiceItem = null
                                        model.ui.downloadItem(item)
                                    }) { Text(getString(R.string.download_in_app)) }
                                },
                                dismissButton = {
                                    TextButton(onClick = {
                                        model.ui.pendingFolderExportItem = item
                                        downloadChoiceItem = null
                                        val savedFolder = savedDownloadFolder
                                        val hasPersistedAccess = savedFolder != null && contentResolver.persistedUriPermissions.any {
                                            it.uri == savedFolder && it.isWritePermission
                                        }
                                        if (hasPersistedAccess) {
                                            model.ui.pendingFolderExportItem = null
                                            model.ui.exportItemToFolder(item, savedFolder!!)
                                        } else {
                                            downloadFolderPicker.launch(savedFolder)
                                        }
                                    }) {
                                        Text(
                                            getString(
                                                if (savedDownloadFolder == null) {
                                                    R.string.download_phone_storage
                                                } else {
                                                    R.string.download_phone_storage_saved
                                                },
                                            ),
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun DownloadNotificationPermissionEffect(
        model: LyraModel,
        onRequestNotifications: () -> Unit,
    ) {
        val downloading by remember(model) {
            model.ui.downloadCollections.map { map -> map.values.any { it.isActive } }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = false)
        LaunchedEffect(downloading) {
            if (downloading && Build.VERSION.SDK_INT >= 33) {
                val shouldAsk = withContext(Dispatchers.IO) {
                    if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                        false
                    } else {
                        val preferences = getSharedPreferences("download_notifications", MODE_PRIVATE)
                        val firstTime = !preferences.getBoolean("requested", false)
                        if (firstTime) preferences.edit().putBoolean("requested", true).apply()
                        firstTime
                    }
                }
                if (shouldAsk) {
                    onRequestNotifications()
                }
            }
        }
    }

    @Composable
    private fun LyraRootCompositionLocals(
        model: LyraModel,
        content: @Composable () -> Unit,
    ) {
        val showScrollbar by model.ui.settings.collectSelectedAsState { it.showScrollbar }
        val compactLists by model.ui.settings.collectSelectedAsState { it.compactLists }
        val showQualityInLists by model.ui.settings.collectSelectedAsState { it.showQualityInLists }
        val swipePair by model.ui.settings.collectSelectedAsState { it.swipeRight to it.swipeLeft }
        val showQualityState = rememberUpdatedState(showQualityInLists)
        // Stable lambda reads snapshot state only inside row composables that render quality labels.
        val quality = remember(model) {
            { song: Song -> if (showQualityState.value) model.ui.qualityOfObserved(song) else null }
        }
        val swipe = remember(swipePair) {
            app.lyra.music.ui.components.TrackSwipeConfig(
                app.lyra.music.ui.components.TrackSwipeAction.of(swipePair.first),
                app.lyra.music.ui.components.TrackSwipeAction.of(swipePair.second),
            ) { action, song ->
                when (action) {
                    app.lyra.music.ui.components.TrackSwipeAction.ADD_TO_QUEUE -> model.ui.addSongToQueue(song)
                    app.lyra.music.ui.components.TrackSwipeAction.PLAY_NEXT -> model.ui.addSongNextToQueue(song)
                    app.lyra.music.ui.components.TrackSwipeAction.LIKE -> model.ui.toggleFavoriteSpecificSong(song)
                    else -> Unit
                }
            }
        }
        CompositionLocalProvider(
            LocalShowScrollbar provides showScrollbar,
            LocalTrackQuality provides quality,
            app.lyra.music.ui.components.LocalCompactLists provides compactLists,
            app.lyra.music.ui.components.LocalSourceBadges provides false,
            app.lyra.music.ui.components.LocalTrackSwipe provides swipe,
            content = content,
        )
    }

    override fun onPause() {
        super.onPause()
        app.lyra.music.data.preferences.SettingsStore.get(this).flush()
        app.lyra.music.data.secrets.EasterEggStore.get(this).flush()
        app.lyra.music.data.secrets.MidnightThoughtStore.get(this).flush()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingSharedLink.value = sharedSpotifyLink(intent)
    }

    private fun sharedSpotifyLink(intent: Intent?): String? = when (intent?.action) {
        Intent.ACTION_VIEW -> intent.dataString
        Intent.ACTION_SEND -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() ?: intent.dataString
        else -> null
    }

    private companion object {
        const val KEY_CONFIG_RECREATION = "lyra_config_recreation"
    }
}
