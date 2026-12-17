package app.lyra.music.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import app.lyra.music.BuildConfig
import app.lyra.music.R
import app.lyra.music.data.AudioQuality
import app.lyra.music.playback.EqualizerRuntime
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraChip
import app.lyra.music.ui.components.LyraEmptyState
import app.lyra.music.ui.components.LyraPageScaffold
import app.lyra.music.ui.components.LyraSearchField
import app.lyra.music.ui.components.SmartImage
import app.lyra.music.ui.components.SmartImageCompactListTargetSize
import app.lyra.music.ui.components.TrackSwipeAction
import app.lyra.music.ui.components.lyraThemeNameRes
import app.lyra.music.ui.navigation.Screen
import app.lyra.music.ui.navigation.navigateSafely
import app.lyra.music.ui.screens.detail.AudioCacheScreen
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.state.LyraModelLibraryFacade
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.ui.theme.resolveLyraThemePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun SettingsScaffold(
    title: String,
    navController: NavHostController,
    content: @Composable ColumnScope.() -> Unit,
) {
    val spacing = LyraTheme.spacing
    LyraPageScaffold(
        title = title,
        onBack = { navController.popBackStack() },
    ) { inner ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = 840.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        PaddingValues(
                            start = spacing.pageGutter,
                            end = spacing.pageGutter,
                            top = spacing.space2,
                            bottom = spacing.space6 + spacing.dockHeight,
                        ),
                    ),
                verticalArrangement = Arrangement.spacedBy(spacing.space4),
                content = content,
            )
        }
    }
}

private enum class SettingsScope {
    ALL,
    AUDIO,
    LIBRARY,
    SYSTEM,
}

private data class SettingsSearchEntry(
    val title: String,
    val subtitle: String,
    val categoryLabel: String,
    val keywords: String,
    val route: String,
)

private data class SettingsWorkspaceTile(
    val categoryId: String,
    val title: String,
    val liveMetric: String,
    val subtitle: String,
    val icon: ImageVector,
    val scope: SettingsScope,
    val badge: String? = null,
    val highlight: Boolean = false,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(accountFacade: LyraModelAccountAndSettingsFacade, navController: NavHostController) {
    val settings by accountFacade.settings.collectAsStateWithLifecycle()
    val discovery by accountFacade.discovery.collectAsStateWithLifecycle()
    val google by accountFacade.youtubeAccount.collectAsStateWithLifecycle()
    val spotifyProfile by accountFacade.spotifyProfile.collectAsStateWithLifecycle()
    val localTracks by accountFacade.localTracks.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedScope by rememberSaveable { mutableStateOf(SettingsScope.ALL) }
    var audioCacheBytes by remember { mutableLongStateOf(0L) }

    LaunchedEffect(settings.audioCacheLimitMb) {
        audioCacheBytes = withContext(Dispatchers.IO) { accountFacade.audioCacheUsedBytes() }
    }

    val eqStatusFlow = remember(context) {
        val repo = EqualizerRuntime.repository(context)
        combine(repo.equalizerEnabledFlow, repo.equalizerPresetFlow) { enabled, preset ->
            enabled to preset
        }
    }
    val eqStatus by eqStatusFlow.collectAsStateWithLifecycle(initialValue = false to "")
    val (eqEnabled, eqPreset) = eqStatus
    val eqSubtitle = if (eqEnabled) {
        stringResource(R.string.lyra_eq_active_preset, eqPreset.ifBlank { stringResource(R.string.lyra_eq_custom_option) })
    } else {
        stringResource(R.string.lyra_eq_standby)
    }

    fun openCategory(id: String) = navController.navigateSafely(Screen.SettingsCategory.createRoute(id))

    val activeThemeName = stringResource(
        lyraThemeNameRes(resolveLyraThemePreset(themeMode = settings.themeMode, isSystemDark = isSystemInDarkTheme())),
    )
    val appearanceCat = stringResource(R.string.settings_category_appearance_title)
    val playbackCat = stringResource(R.string.settings_category_playback_title)
    val homeCat = stringResource(R.string.settings_home_title)
    val libraryCat = stringResource(R.string.lyra_settings_cat_library_title)
    val audioCat = stringResource(R.string.lyra_settings_cat_audio_title)
    val storageCat = stringResource(R.string.settings_storage_title)
    val lyricsCat = stringResource(R.string.lyra_settings_cat_lyrics_title)
    val notificationsCat = stringResource(R.string.lyra_settings_cat_notifications_title)
    val integrationsCat = stringResource(R.string.lyra_settings_cat_integrations_title)
    val jamCat = stringResource(R.string.lyra_settings_cat_jam_title)
    val privacyCat = stringResource(R.string.settings_privacy_title)
    val backupCat = stringResource(R.string.settings_category_backup_title)
    val updatesCat = stringResource(R.string.update_settings_title)
    val aboutCat = stringResource(R.string.lyra_settings_cat_about_title)
    val licensesTitle = stringResource(R.string.lyra_about_licenses_title)
    val accountCat = stringResource(R.string.settings_accounts_title)
    val audioCacheCat = stringResource(R.string.audio_cache_title)

    val wifiQualityLabel = stringResource(
        when (AudioQuality.of(settings.streamingQualityWifi, AudioQuality.WifiDefault)) {
            AudioQuality.LOW -> R.string.audio_quality_low
            AudioQuality.NORMAL -> R.string.audio_quality_normal
            AudioQuality.HIGH -> R.string.audio_quality_high
            AudioQuality.LOSSLESS -> R.string.audio_quality_lossless
        },
    )
    val rightSwipeLabel = stringResource(
        when (TrackSwipeAction.of(settings.swipeRight)) {
            TrackSwipeAction.ADD_TO_QUEUE -> R.string.swipe_action_queue
            TrackSwipeAction.PLAY_NEXT -> R.string.swipe_action_next
            TrackSwipeAction.LIKE -> R.string.swipe_action_like
            TrackSwipeAction.REMOVE -> R.string.swipe_action_remove
            TrackSwipeAction.NONE -> R.string.swipe_action_none
        },
    )
    val cacheSummary = stringResource(
        R.string.audio_cache_usage,
        formatSize(audioCacheBytes),
        formatSize(settings.audioCacheLimitMb * 1024L * 1024L),
    )

    val workspaceTiles = remember(
        activeThemeName,
        wifiQualityLabel,
        eqSubtitle,
        eqEnabled,
        rightSwipeLabel,
        cacheSummary,
        settings.wordByWordLyrics,
        settings.homeMixesDialEnabled,
        settings.homeArtistDialEnabled,
        settings.homeLuckyTileEnabled,
        appearanceCat,
        audioCat,
        playbackCat,
        lyricsCat,
        storageCat,
        homeCat,
    ) {
        listOf(
            SettingsWorkspaceTile(
                categoryId = "appearance",
                title = appearanceCat,
                liveMetric = activeThemeName,
                subtitle = "Theme · Language · App icon",
                icon = LyraIcons.Palette,
                scope = SettingsScope.SYSTEM,
            ),
            SettingsWorkspaceTile(
                categoryId = "audio",
                title = audioCat,
                liveMetric = "$wifiQualityLabel · $eqSubtitle",
                subtitle = "Equalizer · Quality · Normalization",
                icon = LyraIcons.Equalizer,
                scope = SettingsScope.AUDIO,
                badge = if (eqEnabled) "EQ" else null,
                highlight = eqEnabled,
            ),
            SettingsWorkspaceTile(
                categoryId = "playback",
                title = playbackCat,
                liveMetric = rightSwipeLabel,
                subtitle = "Swipe actions · Queue · Background",
                icon = LyraIcons.MusicNote,
                scope = SettingsScope.AUDIO,
            ),
            SettingsWorkspaceTile(
                categoryId = "lyrics",
                title = lyricsCat,
                liveMetric = if (settings.wordByWordLyrics) "Word-by-word" else "Line-synced",
                subtitle = "Sync · Providers · Immersive mode",
                icon = LyraIcons.Lyrics,
                scope = SettingsScope.LIBRARY,
                highlight = settings.wordByWordLyrics,
            ),
            SettingsWorkspaceTile(
                categoryId = "storage",
                title = storageCat,
                liveMetric = cacheSummary,
                subtitle = "Offline downloads · Audio cache",
                icon = LyraIcons.Storage,
                scope = SettingsScope.LIBRARY,
            ),
            SettingsWorkspaceTile(
                categoryId = "home",
                title = homeCat,
                liveMetric = listOfNotNull(
                    "Mixes".takeIf { settings.homeMixesDialEnabled },
                    "Artists".takeIf { settings.homeArtistDialEnabled },
                    "Surprise".takeIf { settings.homeLuckyTileEnabled },
                ).joinToString(" · ").ifBlank { "Minimal" },
                subtitle = "Mixes dial · Artist rotation",
                icon = LyraIcons.ListenOutline,
                scope = SettingsScope.LIBRARY,
            ),
        )
    }

    val utilityRows = remember(
        libraryCat,
        integrationsCat,
        notificationsCat,
        privacyCat,
        backupCat,
        updatesCat,
        aboutCat,
        jamCat,
        localTracks.size,
        discovery.addonsEnabled,
    ) {
        buildList {
            add(
                SettingsWorkspaceTile(
                    categoryId = "library",
                    title = libraryCat,
                    liveMetric = "${localTracks.size} local",
                    subtitle = "Device scan · Playlists · Cover actions",
                    icon = LyraIcons.ShelfOutline,
                    scope = SettingsScope.LIBRARY,
                ),
            )
            add(
                SettingsWorkspaceTile(
                    categoryId = "integrations",
                    title = integrationsCat,
                    liveMetric = if (discovery.addonsEnabled) "Add-ons" else "Services",
                    subtitle = "Spotify · YouTube · Add-ons",
                    icon = LyraIcons.Link,
                    scope = SettingsScope.SYSTEM,
                ),
            )
            add(
                SettingsWorkspaceTile(
                    categoryId = "jam",
                    title = jamCat,
                    liveMetric = "Wi-Fi",
                    subtitle = "Local shared listening",
                    icon = LyraIcons.JamRoomOutline,
                    scope = SettingsScope.SYSTEM,
                ),
            )
            add(
                SettingsWorkspaceTile(
                    categoryId = "notifications",
                    title = notificationsCat,
                    liveMetric = "Channels",
                    subtitle = "Media & downloads notifications",
                    icon = Icons.Outlined.Notifications,
                    scope = SettingsScope.SYSTEM,
                ),
            )
            add(
                SettingsWorkspaceTile(
                    categoryId = "privacy",
                    title = privacyCat,
                    liveMetric = "Local only",
                    subtitle = "Clear search & listening history",
                    icon = LyraIcons.Lock,
                    scope = SettingsScope.SYSTEM,
                ),
            )
            add(
                SettingsWorkspaceTile(
                    categoryId = "backup",
                    title = backupCat,
                    liveMetric = "JSON",
                    subtitle = "Export, import & defaults",
                    icon = LyraIcons.History,
                    scope = SettingsScope.SYSTEM,
                ),
            )
            add(
                SettingsWorkspaceTile(
                    categoryId = "updates",
                    title = updatesCat,
                    liveMetric = "v${BuildConfig.VERSION_NAME}",
                    subtitle = "App version & release status",
                    icon = LyraIcons.Download,
                    scope = SettingsScope.SYSTEM,
                ),
            )
            add(
                SettingsWorkspaceTile(
                    categoryId = "about",
                    title = aboutCat,
                    liveMetric = "LYRA",
                    subtitle = "Tour replay · Diagnostics · Info",
                    icon = LyraIcons.Info,
                    scope = SettingsScope.SYSTEM,
                ),
            )
        }
    }

    val searchableEntries = remember(
        activeThemeName,
        eqSubtitle,
        accountCat,
        appearanceCat,
        playbackCat,
        homeCat,
        libraryCat,
        audioCat,
        storageCat,
        audioCacheCat,
        lyricsCat,
        notificationsCat,
        integrationsCat,
        jamCat,
        privacyCat,
        backupCat,
        updatesCat,
        aboutCat,
        licensesTitle,
    ) {
        listOf(
            SettingsSearchEntry(accountCat, "Spotify · YouTube Music · Google sign-in", accountCat, "account spotify youtube google login sign out guest", Screen.SettingsCategory.createRoute("account")),
            SettingsSearchEntry(appearanceCat, "$activeThemeName · Language · App Icon · List Density", appearanceCat, "theme graphite auric obsidian bronze dark light icon language english hindi marathi compact scrollbar", Screen.SettingsCategory.createRoute("appearance")),
            SettingsSearchEntry(homeCat, "Mixes dial, Artists in rotation, Surprise pick", homeCat, "home listen dials mixes artist local rotation surprise", Screen.SettingsCategory.createRoute("home")),
            SettingsSearchEntry(libraryCat, "Device audio rescan · Shelf stats · Cover & detail actions", libraryCat, "library rescan device audio tracks mediastore cover album playlist buttons pages", Screen.SettingsCategory.createRoute("library")),
            SettingsSearchEntry(playbackCat, "Queue · Background · Swipes · Start tab · Haptics", playbackCat, "shuffle queue history headphones background volume swipe haptics start tab", Screen.SettingsCategory.createRoute("playback")),
            SettingsSearchEntry(audioCat, "$eqSubtitle · Streaming quality · Lossless · Normalization", audioCat, "eq equalizer bands preset bass boost virtualizer loudness wifi mobile lossless bitrate normalization", Screen.SettingsCategory.createRoute("audio")),
            SettingsSearchEntry(storageCat, "Downloads · Audio cache limit · Preloading · Clear caches", storageCat, "offline cache limit preload mobile cleanup storage images catalog lyrics", Screen.SettingsCategory.createRoute("storage")),
            SettingsSearchEntry(audioCacheCat, "Manage cached audio tracks & preloading count", storageCat, "recent audio cache limit preload tracks", Screen.SettingsCategory.createRoute("audio_cache")),
            SettingsSearchEntry(lyricsCat, "Word-by-word sync · LrcLib · Spotify · KuGou · Immersive mode", lyricsCat, "lyrics provider sync word word-by-word syllable karaoke offset fade timeout immersive lrclib kugou betterlyrics", Screen.SettingsCategory.createRoute("lyrics")),
            SettingsSearchEntry(notificationsCat, "Permission status · Media & downloads notification channels", notificationsCat, "notifications permission media lockscreen downloads channel", Screen.SettingsCategory.createRoute("notifications")),
            SettingsSearchEntry(integrationsCat, "Spotify · Google / YouTube Music · Add-ons", integrationsCat, "spotify google youtube addons lossless", Screen.SettingsCategory.createRoute("integrations")),
            SettingsSearchEntry(jamCat, "Shared listening session & real-time local sync", jamCat, "jam party listen together host room code qr hotspot", Screen.SettingsCategory.createRoute("jam")),
            SettingsSearchEntry(privacyCat, "Clear search history · Clear listening history · Local storage", privacyCat, "privacy clear search history listening history telemetry", Screen.SettingsCategory.createRoute("privacy")),
            SettingsSearchEntry(backupCat, "Export JSON · Import backup · Reset settings to defaults", backupCat, "backup export import restore reset defaults json", Screen.SettingsCategory.createRoute("backup")),
            SettingsSearchEntry(updatesCat, "Version ${BuildConfig.VERSION_NAME} · Release status", updatesCat, "update version release apk", Screen.SettingsCategory.createRoute("updates")),
            SettingsSearchEntry(aboutCat, "LYRA identity · Replay tour · Diagnostics log · Licenses", aboutCat, "about lyra replay tour onboarding welcome diagnostics bug report crash license gpl ofl mit credits", Screen.SettingsCategory.createRoute("about")),
            SettingsSearchEntry(licensesTitle, "GPL-3.0 · Font OFL-1.1 · Third-party notices", aboutCat, "license legal gpl ofl mit credits notices copyright warranty fonts", Screen.SettingsCategory.createRoute("licenses")),
        )
    }

    val normalizedQuery = searchQuery.trim().lowercase(Locale.ROOT)
    val searchResults = remember(normalizedQuery, searchableEntries) {
        if (normalizedQuery.isBlank()) {
            emptyList()
        } else {
            searchableEntries.filter { entry ->
                entry.title.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                    entry.subtitle.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                    entry.categoryLabel.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                    entry.keywords.contains(normalizedQuery)
            }
        }
    }

    SettingsScaffold(stringResource(R.string.common_settings), navController) {
        val spotify = spotifyProfile.takeIf { discovery.spotifyEnabled }
        val connectedServices = listOfNotNull(
            stringResource(R.string.search_source_spotify).takeIf { discovery.spotifyEnabled },
            stringResource(R.string.search_source_youtube).takeIf { google != null },
        )

        // 1. Studio Connectivity & Profile Control Card
        LyraCard(
            shape = LyraShapes.Card,
            containerColor = colors.surfaceLow,
            borderColor = colors.hairline,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(spacing.space4),
                verticalArrangement = Arrangement.spacedBy(spacing.space3),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                ) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(CircleShape)
                            .background(colors.surfaceHigh)
                            .border(spacing.hairline, colors.hairline, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        AccountPicture(spotify?.imageUrl ?: google?.photoUrl)
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = spotify?.displayName ?: google?.name ?: stringResource(R.string.settings_accounts_title),
                            style = typography.headlineSection,
                            color = colors.primaryText,
                            maxLines = 1,
                        )
                        if (connectedServices.isEmpty()) {
                            Text(
                                text = stringResource(R.string.settings_account_guest_subtitle),
                                style = typography.bodySecondary,
                                color = colors.secondaryText,
                                maxLines = 1,
                            )
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                connectedServices.forEach { serviceName ->
                                    LyraBadge(text = serviceName, tone = LyraBadgeTone.IrisTonal)
                                }
                            }
                        }
                    }
                    LyraButton(
                        text = stringResource(R.string.lyra_settings_manage_account),
                        onClick = { openCategory("account") },
                        size = LyraButtonSize.Compact,
                        style = LyraButtonStyle.Outlined,
                    )
                }

                HorizontalDivider(color = colors.hairline)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.space1),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LyraChip(
                        label = stringResource(R.string.offline_mode_title),
                        selected = settings.offlineMode,
                        onClick = { accountFacade.updateSettings { it.copy(offlineMode = !it.offlineMode) } },
                        leadingIcon = LyraIcons.CloudOff,
                        modifier = Modifier.weight(1f),
                    )
                    LyraChip(
                        label = activeThemeName,
                        selected = false,
                        onClick = { openCategory("appearance") },
                        leadingIcon = LyraIcons.Palette,
                        modifier = Modifier.weight(1f),
                    )
                    LyraChip(
                        label = if (eqEnabled) eqSubtitle else stringResource(R.string.lyra_settings_open_equalizer),
                        selected = eqEnabled,
                        onClick = { navController.navigateSafely(Screen.Equalizer.route) },
                        leadingIcon = LyraIcons.Equalizer,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // 2. Live Search & Scope Filter Bar
        LyraSearchField(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = stringResource(R.string.lyra_settings_search_placeholder),
            clearDescription = stringResource(R.string.common_clear_search),
        )

        if (normalizedQuery.isNotBlank()) {
            if (searchResults.isEmpty()) {
                LyraEmptyState(
                    title = stringResource(R.string.lyra_settings_search_empty_title),
                    message = stringResource(R.string.lyra_settings_search_empty_body),
                    icon = LyraIcons.Search,
                )
            } else {
                LyraCard(
                    shape = LyraShapes.Card,
                    containerColor = colors.surfaceLow,
                    borderColor = colors.hairline,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        searchResults.forEachIndexed { idx, entry ->
                            if (idx > 0) HorizontalDivider(color = colors.hairline)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { navController.navigateSafely(entry.route) },
                            ) {
                                SettingsRow(
                                    title = entry.title,
                                    subtitle = entry.subtitle,
                                    leadingIcon = null,
                                    titleColor = colors.primaryText,
                                ) {
                                    LyraBadge(text = entry.categoryLabel, tone = LyraBadgeTone.Neutral)
                                    SettingsChevron()
                                }
                            }
                        }
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsScope.entries.forEach { scope ->
                    val label = stringResource(
                        when (scope) {
                            SettingsScope.ALL -> R.string.lyra_settings_scope_all
                            SettingsScope.AUDIO -> R.string.lyra_settings_scope_audio
                            SettingsScope.LIBRARY -> R.string.lyra_settings_scope_library
                            SettingsScope.SYSTEM -> R.string.lyra_settings_scope_system
                        },
                    )
                    LyraChip(
                        label = label,
                        selected = selectedScope == scope,
                        onClick = { selectedScope = scope },
                    )
                }
            }

            if (selectedScope == SettingsScope.ALL || selectedScope == SettingsScope.AUDIO) {
                SettingsSection(title = stringResource(R.string.lyra_settings_quick_controls)) {
                    SwitchSettingItem(
                        title = stringResource(R.string.lyra_settings_word_lyrics_title),
                        subtitle = stringResource(R.string.lyra_settings_word_lyrics_subtitle),
                        checked = settings.wordByWordLyrics,
                        onCheckedChange = { enabled -> accountFacade.updateSettings { it.copy(wordByWordLyrics = enabled) } },
                        leadingIcon = { Icon(LyraIcons.Lyrics, null, tint = colors.secondaryText) },
                    )
                    SwitchSettingItem(
                        title = stringResource(R.string.settings_normalization_title),
                        subtitle = stringResource(R.string.settings_normalization_subtitle),
                        checked = settings.audioNormalization,
                        onCheckedChange = { enabled -> accountFacade.updateSettings { it.copy(audioNormalization = enabled) } },
                        leadingIcon = { Icon(LyraIcons.VolumeUp, null, tint = colors.secondaryText) },
                    )
                }
            }

            val visibleTiles = remember(selectedScope, workspaceTiles) {
                if (selectedScope == SettingsScope.ALL) workspaceTiles
                else workspaceTiles.filter { it.scope == selectedScope }
            }
            if (visibleTiles.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.space2)) {
                    Text(
                        text = stringResource(R.string.lyra_settings_workspace_section).uppercase(),
                        style = typography.studioLabel,
                        color = colors.secondaryText,
                        modifier = Modifier.padding(start = spacing.space1),
                    )
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val columns = if (maxWidth >= 660.dp) 3 else 2
                        Column(verticalArrangement = Arrangement.spacedBy(spacing.space2)) {
                            visibleTiles.chunked(columns).forEach { rowTiles ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                                ) {
                                    rowTiles.forEach { tile ->
                                        SettingsBentoTile(
                                            tile = tile,
                                            onClick = { openCategory(tile.categoryId) },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    repeat(columns - rowTiles.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val visibleUtilities = remember(selectedScope, utilityRows) {
                if (selectedScope == SettingsScope.ALL) utilityRows
                else utilityRows.filter { it.scope == selectedScope }
            }
            if (visibleUtilities.isNotEmpty()) {
                SettingsSection(title = stringResource(R.string.lyra_settings_group_system)) {
                    visibleUtilities.forEach { item ->
                        SettingsItem(
                            title = item.title,
                            subtitle = item.subtitle,
                            leadingIcon = { Icon(item.icon, null, tint = colors.secondaryText) },
                            onClick = { openCategory(item.categoryId) },
                            trailingIcon = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                                ) {
                                    LyraBadge(text = item.liveMetric, tone = LyraBadgeTone.Neutral)
                                    SettingsChevron()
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
private fun SettingsBentoTile(
    tile: SettingsWorkspaceTile,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val container = if (tile.highlight) colors.surface else colors.surfaceLow
    val border = if (tile.highlight) colors.interactiveAccent.copy(alpha = 0.35f) else colors.hairline

    LyraCard(
        modifier = modifier,
        shape = LyraShapes.Card,
        containerColor = container,
        borderColor = border,
        onClick = onClick,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.space3),
            verticalArrangement = Arrangement.spacedBy(spacing.space2),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(LyraShapes.Control)
                        .background(
                            if (tile.highlight) colors.tonalAccentContainer else colors.surfaceHigh,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = tile.icon,
                        contentDescription = null,
                        tint = if (tile.highlight) colors.interactiveAccent else colors.primaryText,
                        modifier = Modifier.size(18.dp),
                    )
                }
                if (tile.badge != null) {
                    LyraBadge(text = tile.badge, tone = LyraBadgeTone.IrisTonal)
                } else {
                    SettingsChevron()
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = tile.title,
                    style = typography.titleCard,
                    color = colors.primaryText,
                    maxLines = 1,
                )
                Text(
                    text = tile.liveMetric,
                    style = typography.bodySecondary,
                    fontWeight = FontWeight.Medium,
                    color = colors.highlight,
                    maxLines = 1,
                )
                Text(
                    text = tile.subtitle,
                    style = typography.bodySecondary,
                    color = colors.tertiaryText,
                    maxLines = 1,
                )
            }
        }
    }
}

/** A signed-in account's picture filling its circle, or a person glyph when there is none. */
@Composable
internal fun AccountPicture(url: String?) {
    if (url != null) {
        SmartImage(
            model = url,
            contentDescription = null,
            modifier = Modifier.fillMaxSize().clip(CircleShape),
            contentScale = ContentScale.Crop,
            shape = CircleShape,
            targetSize = SmartImageCompactListTargetSize,
        )
    } else {
        Icon(LyraIcons.Person, null, Modifier.size(28.dp), tint = LyraTheme.colors.secondaryText)
    }
}

@Composable
fun SettingsCategoryScreen(
    accountFacade: LyraModelAccountAndSettingsFacade,
    libraryFacade: LyraModelLibraryFacade,
    navController: NavHostController,
    category: String,
) {
    when (category) {
        "appearance" -> AppearanceSettings(accountFacade, navController)
        "playback", "behavior" -> PlaybackSettings(accountFacade, navController)
        "audio" -> AudioSettings(accountFacade, navController)
        "library" -> LibrarySettings(accountFacade, libraryFacade, navController)
        "lyrics" -> LyricsSettings(accountFacade, navController)
        "storage" -> StorageSettings(accountFacade, libraryFacade, navController)
        "audio_cache" -> AudioCacheScreen(accountFacade, navController)
        "notifications" -> NotificationsSettings(navController)
        "integrations" -> IntegrationsSettings(accountFacade, navController)
        "jam" -> JamSettings(navController)
        "privacy" -> PrivacySettings(accountFacade, navController)
        "backup" -> BackupSettings(accountFacade, navController)
        "updates" -> UpdatesSettings(navController)
        "about" -> AboutSettings(accountFacade, navController)
        "licenses" -> LicensesSettings(navController)
        "account" -> AccountSettings(accountFacade, navController)
        "home" -> HomeSettings(accountFacade, navController)
        "pages" -> PageActionsSettings(accountFacade, navController)
        "diagnostics" -> DiagnosticsSettings(accountFacade, navController)
        "addons" -> AddonsSettings(accountFacade, navController)
        else -> AboutSettings(accountFacade, navController)
    }
}

@Composable
internal fun SettingsCardRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
) {
    val colors = LyraTheme.colors
    LyraCard(modifier = Modifier.fillMaxWidth()) {
        SettingsRow(
            title = title,
            subtitle = subtitle,
            leadingIcon = { Icon(icon, null, tint = colors.secondaryText) },
            titleColor = colors.primaryText,
        )
    }
}

