package app.lyra.music.ui.screens.settings

import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import app.lyra.music.R
import app.lyra.music.data.LocalLibrary
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.navigation.Screen
import app.lyra.music.ui.navigation.navigateSafely
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.state.LyraModelLibraryFacade
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraTheme
import coil.imageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

internal fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(Locale.getDefault(), "%.1f GB", bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> String.format(Locale.getDefault(), "%.0f MB", bytes / (1L shl 20).toDouble())
    else -> "${bytes / 1024} KB"
}

@Composable
internal fun LibrarySettings(
    accountFacade: LyraModelAccountAndSettingsFacade,
    libraryFacade: LyraModelLibraryFacade,
    navController: NavHostController,
) {
    val context = LocalContext.current
    val settings by accountFacade.settings.collectAsStateWithLifecycle()
    val localTracks by libraryFacade.localTracks.collectAsStateWithLifecycle()
    val localPlaylists by libraryFacade.localPlaylists.collectAsStateWithLifecycle()
    val youTubePlaylists by libraryFacade.youTubePlaylists.collectAsStateWithLifecycle()
    val library by libraryFacade.library.collectAsStateWithLifecycle()
    val downloads by libraryFacade.downloads.collectAsStateWithLifecycle()
    val colors = LyraTheme.colors

    val lifecycleOwner = LocalLifecycleOwner.current
    var hasAudioPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, LocalLibrary.PERMISSION) == PackageManager.PERMISSION_GRANTED,
        )
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasAudioPermission = ContextCompat.checkSelfPermission(context, LocalLibrary.PERMISSION) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var awaitingRescanToast by remember { mutableStateOf(false) }
    val rescanDoneFmt = stringResource(R.string.lyra_settings_library_rescan_done, localTracks.size)
    LaunchedEffect(awaitingRescanToast, localTracks) {
        if (!awaitingRescanToast) return@LaunchedEffect
        kotlinx.coroutines.delay(450L)
        Toast.makeText(context, rescanDoneFmt, Toast.LENGTH_SHORT).show()
        awaitingRescanToast = false
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasAudioPermission = granted
        if (granted) {
            libraryFacade.refreshLocalTracks()
        }
    }

    val playlistTotal = localPlaylists.size + youTubePlaylists.size + (library.content?.playlists?.size ?: 0)
    val artistTotal = library.content?.artists?.size ?: 0

    SettingsScaffold(stringResource(R.string.lyra_settings_cat_library_title), navController) {
        SettingsSection(title = stringResource(R.string.lyra_settings_library_summary_section)) {
            SettingsRow(
                title = stringResource(R.string.lyra_settings_library_device_count, localTracks.size),
                subtitle = stringResource(
                    R.string.lyra_settings_library_collections_summary,
                    playlistTotal,
                    artistTotal,
                    downloads.size,
                ),
                leadingIcon = { Icon(LyraIcons.AudioFile, null, tint = colors.secondaryText) },
            )
            SettingsItem(
                title = stringResource(
                    if (hasAudioPermission) R.string.lyra_settings_library_rescan_title
                    else R.string.lyra_settings_library_grant_permission,
                ),
                subtitle = stringResource(
                    if (hasAudioPermission) R.string.lyra_settings_library_rescan_subtitle
                    else R.string.lyra_settings_library_permission_needed,
                ),
                leadingIcon = { Icon(LyraIcons.Refresh, null, tint = colors.interactiveAccent) },
                onClick = {
                    if (hasAudioPermission) {
                        awaitingRescanToast = true
                        libraryFacade.refreshLocalTracks()
                    } else {
                        permissionLauncher.launch(LocalLibrary.PERMISSION)
                    }
                },
                trailingIcon = {
                    LyraBadge(
                        text = if (hasAudioPermission) stringResource(R.string.library_tab_local) else stringResource(R.string.lyra_notifications_grant_action),
                        tone = if (hasAudioPermission) LyraBadgeTone.IrisTonal else LyraBadgeTone.Warning,
                    )
                },
            )
        }

        SettingsSection(title = stringResource(R.string.settings_pages_title)) {
            SwitchSettingItem(
                title = stringResource(R.string.settings_full_screen_detail_cover_title),
                subtitle = stringResource(R.string.settings_full_screen_detail_cover_subtitle),
                checked = settings.fullScreenDetailCover,
                onCheckedChange = { value -> accountFacade.updateSettings { it.copy(fullScreenDetailCover = value) } },
                leadingIcon = { Icon(LyraIcons.Album, null, tint = colors.secondaryText) },
            )
            SettingsItem(
                title = stringResource(R.string.settings_pages_title),
                subtitle = stringResource(R.string.settings_pages_subtitle),
                leadingIcon = { Icon(LyraIcons.Tune, null, tint = colors.secondaryText) },
                onClick = { navController.navigateSafely(Screen.SettingsCategory.createRoute("pages")) },
                trailingIcon = { SettingsChevron() },
            )
        }
    }
}

@OptIn(coil.annotation.ExperimentalCoilApi::class)
@Composable
internal fun StorageSettings(
    accountFacade: LyraModelAccountAndSettingsFacade,
    libraryFacade: LyraModelLibraryFacade,
    navController: NavHostController,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = LyraTheme.colors
    var imageBytes by remember { mutableLongStateOf(0L) }
    var downloadBytes by remember { mutableLongStateOf(0L) }
    var revision by remember { mutableIntStateOf(0) }
    val downloads by libraryFacade.downloads.collectAsStateWithLifecycle()
    val settings by accountFacade.settings.collectAsStateWithLifecycle()
    var audioBytes by remember { mutableLongStateOf(0L) }
    var catalogBytes by remember { mutableLongStateOf(0L) }
    val storedDownloadBytes by accountFacade.downloadsStoredBytes.collectAsStateWithLifecycle()

    LaunchedEffect(revision, downloads.size, storedDownloadBytes) {
        audioBytes = withContext(Dispatchers.IO) { accountFacade.audioCacheUsedBytes() }
        catalogBytes = withContext(Dispatchers.IO) { accountFacade.catalogUsedBytes() }
        imageBytes = withContext(Dispatchers.IO) { context.imageLoader.diskCache?.size ?: 0L }
        downloadBytes = withContext(Dispatchers.IO) { accountFacade.downloadsSizeBytes() }
    }
    var confirmClearDownloads by remember { mutableStateOf(false) }

    SettingsScaffold(stringResource(R.string.settings_storage_title), navController) {
        SettingsSection(title = stringResource(R.string.settings_section_downloads)) {
            SwitchSettingItem(
                title = stringResource(R.string.offline_mode_title),
                subtitle = stringResource(R.string.offline_mode_description),
                checked = settings.offlineMode,
                onCheckedChange = { enabled -> accountFacade.updateSettings { it.copy(offlineMode = enabled) } },
                leadingIcon = { Icon(LyraIcons.CloudOff, null, tint = colors.secondaryText) },
            )
            ActionSettingsItem(
                title = stringResource(R.string.library_tab_downloads),
                subtitle = stringResource(R.string.downloads_storage, downloads.size, formatSize(downloadBytes)),
                icon = { Icon(LyraIcons.Download, null, tint = colors.secondaryText) },
                primaryActionLabel = stringResource(R.string.common_clear),
                onPrimaryAction = { confirmClearDownloads = true },
                enabled = downloads.isNotEmpty(),
            )
            val savedFolderUri by accountFacade.downloadFolderUri.collectAsStateWithLifecycle()
            SettingsItem(
                title = stringResource(R.string.download_change_phone_folder),
                subtitle = savedFolderUri?.lastPathSegment?.substringAfter(':')?.ifBlank { null }
                    ?: stringResource(R.string.download_phone_storage),
                leadingIcon = { Icon(LyraIcons.Folder, null, tint = colors.secondaryText) },
                onClick = { accountFacade.requestDownloadFolderSelection() },
                trailingIcon = { SettingsChevron() },
            )
        }
        SettingsSection(title = stringResource(R.string.settings_section_cache)) {
            SettingsItem(
                title = stringResource(R.string.audio_cache_title),
                subtitle = stringResource(R.string.audio_cache_usage, formatSize(audioBytes), formatSize(settings.audioCacheLimitMb * 1024L * 1024L)),
                leadingIcon = { Icon(LyraIcons.ShelfOutline, null, tint = colors.secondaryText) },
                onClick = { navController.navigateSafely(Screen.SettingsCategory.createRoute("audio_cache")) },
                trailingIcon = { SettingsChevron() },
            )
            ActionSettingsItem(
                title = stringResource(R.string.catalog_cache_title),
                subtitle = stringResource(R.string.catalog_cache_subtitle, formatSize(catalogBytes)),
                icon = { Icon(LyraIcons.CloudOff, null, tint = colors.secondaryText) },
                primaryActionLabel = stringResource(R.string.common_clear),
                onPrimaryAction = {
                    scope.launch {
                        withContext(Dispatchers.IO) { accountFacade.clearCatalogCache() }
                        revision++
                    }
                },
            )
            ActionSettingsItem(
                title = stringResource(R.string.settings_cache_images_title),
                subtitle = formatSize(imageBytes),
                icon = { Icon(LyraIcons.Image, null, tint = colors.secondaryText) },
                primaryActionLabel = stringResource(R.string.common_clear),
                onPrimaryAction = {
                    scope.launch {
                        withContext(Dispatchers.IO) { context.imageLoader.diskCache?.clear() }
                        context.imageLoader.memoryCache?.clear()
                        revision++
                    }
                },
            )
            val clearedFeedback = stringResource(R.string.lyra_privacy_cleared_feedback)
            ActionSettingsItem(
                title = stringResource(R.string.settings_cache_lyrics_title),
                subtitle = stringResource(R.string.settings_cache_lyrics_subtitle),
                icon = { Icon(LyraIcons.Lyrics, null, tint = colors.secondaryText) },
                primaryActionLabel = stringResource(R.string.common_clear),
                onPrimaryAction = {
                    accountFacade.clearSavedLyrics()
                    Toast.makeText(context, clearedFeedback, Toast.LENGTH_SHORT).show()
                },
            )
        }
    }
    if (confirmClearDownloads) {
        SettingsConfirmDialog(
            title = stringResource(R.string.settings_downloads_clear_title),
            text = stringResource(R.string.settings_downloads_clear_text, downloads.size, formatSize(downloadBytes)),
            confirm = stringResource(R.string.settings_downloads_clear_action),
            onConfirm = { accountFacade.removeAllDownloads() },
            onDismiss = { confirmClearDownloads = false },
        )
    }
}
