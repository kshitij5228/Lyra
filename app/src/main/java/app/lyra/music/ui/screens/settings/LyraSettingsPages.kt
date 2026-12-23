package app.lyra.music.ui.screens.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import app.lyra.music.BuildConfig
import app.lyra.music.R
import app.lyra.music.config.BrandConfig
import app.lyra.music.data.LyraStorageIds
import app.lyra.music.data.Onboarding
import app.lyra.music.data.preferences.lyricsProviderList
import app.lyra.music.data.preferences.withLyricsProvider
import app.lyra.music.data.lyrics.LyricsProvider
import app.lyra.music.data.secrets.EasterEggId
import app.lyra.music.data.secrets.SevenTapDetector
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.navigation.Screen
import app.lyra.music.ui.navigation.navigateSafely
import app.lyra.music.ui.navigation.navigateToTopLevelSafely
import app.lyra.music.ui.utils.LocalAppHapticsConfig
import app.lyra.music.ui.utils.LocalReducedMotion
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.secrets.SevenTapsRevealOverlay
import app.lyra.music.ui.theme.LyraMotion
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.update.AppUpdater
import app.lyra.music.update.GitHubRelease
import app.lyra.music.update.UpdateState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun LyricsSettings(accountFacade: LyraModelAccountAndSettingsFacade, navController: NavHostController) {
    val s by accountFacade.settings.collectAsStateWithLifecycle()
    val update = accountFacade::updateSettings
    val colors = LyraTheme.colors
    val timeoutOptions = linkedMapOf(
        3000L.toString() to stringResource(R.string.lyra_settings_lyrics_timeout_seconds, 3),
        4000L.toString() to stringResource(R.string.lyra_settings_lyrics_timeout_seconds, 4),
        5000L.toString() to stringResource(R.string.lyra_settings_lyrics_timeout_seconds, 5),
        8000L.toString() to stringResource(R.string.lyra_settings_lyrics_timeout_seconds, 8),
        12000L.toString() to stringResource(R.string.lyra_settings_lyrics_timeout_seconds, 12),
    )

    SettingsScaffold(stringResource(R.string.lyra_settings_cat_lyrics_title), navController) {
        SettingsSection(title = stringResource(R.string.settings_lyrics_screen_section)) {
            SwitchSettingItem(
                title = stringResource(R.string.lyra_settings_word_lyrics_title),
                subtitle = stringResource(R.string.lyra_settings_word_lyrics_subtitle),
                checked = s.wordByWordLyrics,
                onCheckedChange = { on -> update { it.copy(wordByWordLyrics = on) } },
                leadingIcon = { Icon(LyraIcons.Lyrics, null, tint = colors.secondaryText) },
            )
            SwitchSettingItem(
                title = stringResource(R.string.settings_immersive_lyrics_title),
                subtitle = stringResource(R.string.settings_immersive_lyrics_subtitle),
                checked = s.immersiveLyrics,
                onCheckedChange = { on -> update { it.copy(immersiveLyrics = on) } },
                leadingIcon = { Icon(LyraIcons.Lyrics, null, tint = colors.secondaryText) },
            )
            if (s.immersiveLyrics) {
                val nearestTimeout = listOf(3000L, 4000L, 5000L, 8000L, 12000L).minByOrNull { kotlin.math.abs(it - s.immersiveLyricsTimeoutMs) } ?: 4000L
                ThemeSelectorItem(
                    label = stringResource(R.string.lyra_settings_lyrics_timeout_title),
                    description = stringResource(R.string.lyra_settings_lyrics_timeout_desc),
                    options = timeoutOptions,
                    selectedKey = nearestTimeout.toString(),
                    onSelectionChanged = { key ->
                        key.toLongOrNull()?.let { ms -> update { it.copy(immersiveLyricsTimeoutMs = ms) } }
                    },
                    leadingIcon = { Icon(LyraIcons.Timer, null, tint = colors.secondaryText) },
                )
            }
        }
        SettingsSection(title = stringResource(R.string.settings_lyrics_sources_section)) {
            val enabled = s.lyricsProviderList()
            LyricsProvider.entries.forEach { provider ->
                val detail = stringResource(provider.detail) +
                    if (provider.wordTimed) " · " + stringResource(R.string.lyrics_provider_word_timed) else ""
                SwitchSettingItem(
                    title = provider.label,
                    subtitle = detail,
                    checked = provider in enabled,
                    onCheckedChange = { on -> update { it.withLyricsProvider(provider, on) } },
                    leadingIcon = { Icon(LyraIcons.Lyrics, null, tint = colors.secondaryText) },
                )
            }
        }
    }
}

@Composable
internal fun NotificationsSettings(navController: NavHostController) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    fun checkEnabled(): Boolean {
        val osEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        return if (Build.VERSION.SDK_INT >= 33) {
            osEnabled && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            osEnabled
        }
    }

    var notificationsEnabled by remember { mutableStateOf(checkEnabled()) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationsEnabled = checkEnabled()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationsEnabled = checkEnabled()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    SettingsScaffold(stringResource(R.string.lyra_settings_cat_notifications_title), navController) {
        LyraCard(
            shape = LyraShapes.Card,
            containerColor = colors.surfaceLow,
            borderColor = colors.hairline,
            showHairline = true,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(spacing.space4),
                verticalArrangement = Arrangement.spacedBy(spacing.space3),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Notifications,
                        contentDescription = null,
                        tint = if (notificationsEnabled) colors.interactiveAccent else colors.secondaryText,
                        modifier = Modifier.size(24.dp),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(
                                if (notificationsEnabled) R.string.lyra_notifications_status_enabled
                                else R.string.lyra_notifications_status_disabled,
                            ),
                            style = typography.titleCompact,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primaryText,
                        )
                        Text(
                            text = stringResource(
                                if (notificationsEnabled) R.string.lyra_notifications_status_detail_on
                                else R.string.lyra_notifications_status_detail_off,
                            ),
                            style = typography.bodySecondary,
                            color = colors.secondaryText,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    if (!notificationsEnabled && Build.VERSION.SDK_INT >= 33) {
                        LyraButton(
                            text = stringResource(R.string.lyra_notifications_grant_action),
                            onClick = { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                            size = LyraButtonSize.Compact,
                            style = LyraButtonStyle.Primary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    LyraButton(
                        text = stringResource(R.string.lyra_notifications_open_system_action),
                        onClick = { openAppNotificationSettings(context) },
                        size = LyraButtonSize.Compact,
                        style = LyraButtonStyle.Outlined,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        SettingsSection(title = stringResource(R.string.lyra_notifications_channels_section)) {
            SettingsItem(
                title = stringResource(R.string.lyra_notifications_channel_playback_title),
                subtitle = stringResource(R.string.lyra_notifications_channel_playback_subtitle),
                leadingIcon = { Icon(LyraIcons.MusicNote, null, tint = colors.secondaryText) },
                onClick = { openChannelNotificationSettings(context, "default_channel_id") },
                trailingIcon = { SettingsChevron() },
            )
            SettingsItem(
                title = stringResource(R.string.lyra_notifications_channel_downloads_title),
                subtitle = stringResource(R.string.lyra_notifications_channel_downloads_subtitle),
                leadingIcon = { Icon(LyraIcons.Download, null, tint = colors.secondaryText) },
                onClick = { openChannelNotificationSettings(context, LyraStorageIds.downloadNotificationChannel) },
                trailingIcon = { SettingsChevron() },
            )
        }
    }
}

private fun openAppNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }
    runCatching { context.startActivity(intent) }.onFailure {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        }
    }
}

private fun openChannelNotificationSettings(context: Context, channelId: String) {
    val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
    }
    if (runCatching { context.startActivity(intent) }.isFailure) {
        openAppNotificationSettings(context)
    }
}

@Composable
internal fun IntegrationsSettings(accountFacade: LyraModelAccountAndSettingsFacade, navController: NavHostController) {
    val discovery by accountFacade.discovery.collectAsStateWithLifecycle()
    val google by accountFacade.youtubeAccount.collectAsStateWithLifecycle()
    val spotifyProfile by accountFacade.spotifyProfile.collectAsStateWithLifecycle()
    val addons by accountFacade.addonsFlow().collectAsStateWithLifecycle()
    val colors = LyraTheme.colors

    val accountSummary = listOfNotNull(
        spotifyProfile?.displayName ?: stringResource(R.string.search_source_spotify).takeIf { discovery.spotifyEnabled },
        google?.name ?: stringResource(R.string.search_source_youtube).takeIf { google != null },
    ).joinToString(" · ").ifBlank { stringResource(R.string.settings_account_guest_subtitle) }

    val addonSummary = stringResource(R.string.lyra_count_items, addons.count { it.enabled })

    SettingsScaffold(stringResource(R.string.lyra_settings_cat_integrations_title), navController) {
        SettingsSection(title = stringResource(R.string.lyra_settings_group_connected)) {
            SettingsItem(
                title = stringResource(R.string.settings_accounts_title),
                subtitle = accountSummary,
                leadingIcon = { Icon(LyraIcons.AccountCircle, null, tint = colors.secondaryText) },
                onClick = { navController.navigateSafely(Screen.SettingsCategory.createRoute("account")) },
                trailingIcon = { SettingsChevron() },
            )
            SettingsItem(
                title = stringResource(R.string.settings_addons_title),
                subtitle = addonSummary,
                leadingIcon = { Icon(LyraIcons.Link, null, tint = colors.secondaryText) },
                onClick = { navController.navigateSafely(Screen.SettingsCategory.createRoute("addons")) },
                trailingIcon = { SettingsChevron() },
            )
        }
    }
}

@Composable
internal fun JamSettings(navController: NavHostController) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val configured = true

    SettingsScaffold(stringResource(R.string.lyra_settings_cat_jam_title), navController) {
        LyraCard(
            shape = LyraShapes.Card,
            containerColor = colors.surfaceLow,
            borderColor = colors.hairline,
            showHairline = true,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(spacing.space4),
                verticalArrangement = Arrangement.spacedBy(spacing.space3),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                ) {
                    Icon(
                        imageVector = LyraIcons.JamRoomOutline,
                        contentDescription = null,
                        tint = colors.interactiveAccent,
                        modifier = Modifier.size(28.dp),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.lyra_jam_settings_hero),
                            style = typography.titleCompact,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primaryText,
                        )
                        LyraBadge(
                            text = stringResource(
                                if (configured) R.string.lyra_jam_settings_status_ready
                                else R.string.lyra_jam_settings_status_missing,
                            ),
                            tone = if (configured) LyraBadgeTone.IrisTonal else LyraBadgeTone.Neutral,
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.lyra_jam_settings_sync_note),
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                )
                LyraButton(
                    text = stringResource(R.string.lyra_jam_settings_open_action),
                    leadingIcon = LyraIcons.JamRoomOutline,
                    onClick = { navController.navigateToTopLevelSafely(Screen.Jam.route) },
                    modifier = Modifier.fillMaxWidth(),
                    size = LyraButtonSize.Compact,
                    style = LyraButtonStyle.Primary,
                )
            }
        }
    }
}

@Composable
internal fun UpdatesSettings(navController: NavHostController) {
    val context = LocalContext.current
    val updater = remember(context) { AppUpdater.get(context) }
    val state by updater.state.collectAsStateWithLifecycle()
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val configured = updater.isConfigured

    val statusText = when {
        !configured -> stringResource(R.string.lyra_updates_unavailable)
        state is UpdateState.Checking -> stringResource(R.string.update_checking)
        state is UpdateState.Current -> stringResource(R.string.update_current_title)
        state is UpdateState.Available -> stringResource(R.string.update_available)
        state is UpdateState.Ready -> stringResource(R.string.update_ready)
        state is UpdateState.Downloading -> stringResource(R.string.update_downloading)
        state is UpdateState.Failed -> stringResource(R.string.update_check_failed)
        state is UpdateState.Unconfigured -> stringResource(R.string.lyra_updates_unavailable)
        else -> stringResource(R.string.update_installed, BuildConfig.VERSION_NAME)
    }

    SettingsScaffold(stringResource(R.string.update_settings_title), navController) {
        LyraCard(
            shape = LyraShapes.Card,
            containerColor = colors.surfaceLow,
            borderColor = colors.hairline,
            showHairline = true,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(spacing.space4),
                verticalArrangement = Arrangement.spacedBy(spacing.space3),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                ) {
                    Icon(
                        if (configured) LyraIcons.Download else LyraIcons.Info,
                        contentDescription = null,
                        tint = if (configured) colors.interactiveAccent else colors.secondaryText,
                        modifier = Modifier.size(24.dp),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.update_installed, BuildConfig.VERSION_NAME),
                            style = typography.titleCompact,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primaryText,
                        )
                        Text(
                            text = statusText,
                            style = typography.bodySecondary,
                            color = colors.secondaryText,
                        )
                    }
                }
                if (configured) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                    ) {
                        when (state) {
                            is UpdateState.Available -> {
                                val available = state as UpdateState.Available
                                LyraButton(
                                    text = stringResource(R.string.update_now),
                                    onClick = { updater.download(available.release) },
                                    size = LyraButtonSize.Compact,
                                    style = LyraButtonStyle.Primary,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            else -> {
                                LyraButton(
                                    text = stringResource(R.string.update_settings_title),
                                    onClick = { updater.check(manual = true) },
                                    enabled = state !is UpdateState.Checking && state !is UpdateState.Downloading,
                                    size = LyraButtonSize.Compact,
                                    style = LyraButtonStyle.Primary,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        if (GitHubRelease.LATEST_PAGE.isNotBlank()) {
                            LyraButton(
                                text = stringResource(R.string.lyra_updates_open_releases),
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, GitHubRelease.LATEST_PAGE.toUri()))
                                    }
                                },
                                size = LyraButtonSize.Compact,
                                style = LyraButtonStyle.Outlined,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AboutSettings(accountFacade: LyraModelAccountAndSettingsFacade, navController: NavHostController) {
    val context = LocalContext.current
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val abi = remember { Build.SUPPORTED_ABIS.firstOrNull().orEmpty().ifBlank { "universal" } }

    val secretState by accountFacade.easterEggState.collectAsStateWithLifecycle()
    val isSevenTapsDiscovered = secretState.isDiscovered(EasterEggId.SEVEN_TAPS)
    val hapticsEnabled = LocalAppHapticsConfig.current.enabled
    val reducedMotion = LocalReducedMotion.current
    val hapticFeedback = LocalHapticFeedback.current
    val tapDetector = remember { SevenTapDetector(clockMs = { SystemClock.elapsedRealtime() }) }
    val coroutineScope = rememberCoroutineScope()
    val tapBounceScale = remember { Animatable(1f) }
    var inFinalApproach by remember { mutableStateOf(false) }
    var approachTick by remember { mutableStateOf(0) }
    var lastTapAtMs by remember { mutableLongStateOf(0L) }
    var showSevenTapsReveal by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(lastTapAtMs) {
        if (lastTapAtMs <= 0L) return@LaunchedEffect
        delay(SevenTapDetector.DEFAULT_WINDOW_MS)
        inFinalApproach = false
        tapDetector.reset()
    }

    val logoBorderColor by animateColorAsState(
        targetValue = if (inFinalApproach) colors.accent else colors.outlineStrong,
        animationSpec = LyraMotion.fast(),
        label = "aboutLogoSecretBorder",
    )
    val logoScale by animateFloatAsState(
        targetValue = if (inFinalApproach && !reducedMotion) {
            if (approachTick % 2 == 0) 1.035f else 1.055f
        } else {
            1f
        },
        animationSpec = LyraMotion.press(),
        label = "aboutLogoSecretScale",
    )

    SettingsScaffold(stringResource(R.string.lyra_settings_cat_about_title), navController) {
        LyraCard(
            shape = LyraShapes.Card,
            containerColor = colors.surfaceLow,
            borderColor = colors.hairline,
            showHairline = true,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(spacing.space4),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.space3),
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_lyra_preview),
                    contentDescription = stringResource(R.string.app_name),
                    modifier = Modifier
                        .size(64.dp)
                        .graphicsLayer {
                            val combinedScale = logoScale * tapBounceScale.value
                            scaleX = combinedScale
                            scaleY = combinedScale
                        }
                        .clip(LyraShapes.LargeControl)
                        .border(spacing.hairline, logoBorderColor, LyraShapes.LargeControl)
                        .background(colors.canvas)
                        .pointerInput(hapticsEnabled, reducedMotion) {
                            detectTapGestures(
                                onTap = {
                                    if (!reducedMotion) {
                                        coroutineScope.launch {
                                            tapBounceScale.snapTo(0.92f)
                                            tapBounceScale.animateTo(
                                                targetValue = 1f,
                                                animationSpec = tween(
                                                    durationMillis = LyraMotion.Fast,
                                                    easing = LyraMotion.EnterEasing,
                                                ),
                                            )
                                        }
                                    }
                                    val progress = tapDetector.onTap()
                                    lastTapAtMs = SystemClock.elapsedRealtime()
                                    if (progress.unlocked) {
                                        inFinalApproach = false
                                        lastTapAtMs = 0L
                                        if (hapticsEnabled) {
                                            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                        }
                                        accountFacade.recordEasterEggDiscovery(EasterEggId.SEVEN_TAPS)
                                        showSevenTapsReveal = true
                                    } else {
                                        inFinalApproach = progress.isFinalApproach
                                        if (progress.isFinalApproach) {
                                            approachTick += 1
                                            if (hapticsEnabled) {
                                                hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        }
                                    }
                                },
                            )
                        },
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = typography.headlineSection,
                        color = colors.primaryText,
                    )
                    Text(
                        text = stringResource(R.string.lyra_about_tagline),
                        style = typography.bodySecondary,
                        color = colors.secondaryText,
                    )
                    Text(
                        text = stringResource(R.string.lyra_about_developer),
                        style = typography.bodySecondary,
                        color = colors.secondaryText,
                    )
                    Text(
                        text = stringResource(R.string.lyra_about_version_abi, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, abi),
                        style = typography.studioTimecode,
                        color = colors.tertiaryText,
                    )
                }
            }
        }

        SettingsSection(title = stringResource(R.string.settings_group_about)) {
            SettingsItem(
                title = stringResource(R.string.lyra_settings_replay_onboarding_title),
                subtitle = stringResource(R.string.lyra_settings_replay_onboarding_subtitle),
                leadingIcon = { Icon(LyraIcons.Refresh, null, tint = colors.interactiveAccent) },
                onClick = { Onboarding.requestReplay(context) },
                trailingIcon = { SettingsChevron() },
            )
            SettingsItem(
                title = stringResource(R.string.diagnostics_title),
                subtitle = stringResource(R.string.diagnostics_subtitle),
                leadingIcon = { Icon(LyraIcons.BugReport, null, tint = colors.secondaryText) },
                onClick = { navController.navigateSafely(Screen.SettingsCategory.createRoute("diagnostics")) },
                trailingIcon = { SettingsChevron() },
            )
            SettingsItem(
                title = stringResource(R.string.update_settings_title),
                subtitle = stringResource(R.string.lyra_settings_cat_updates_subtitle, BuildConfig.VERSION_NAME),
                leadingIcon = { Icon(LyraIcons.Download, null, tint = colors.secondaryText) },
                onClick = { navController.navigateSafely(Screen.SettingsCategory.createRoute("updates")) },
                trailingIcon = { SettingsChevron() },
            )
            SettingsItem(
                title = stringResource(R.string.lyra_about_source_code_title),
                subtitle = stringResource(R.string.lyra_about_source_code_subtitle),
                leadingIcon = { Icon(LyraIcons.Link, null, tint = colors.interactiveAccent) },
                onClick = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, "https://github.com/kshitij5228/Lyra".toUri()))
                    }
                },
                trailingIcon = { SettingsChevron() },
            )
            SettingsItem(
                title = stringResource(R.string.lyra_about_licenses_title),
                subtitle = stringResource(R.string.lyra_about_licenses_subtitle),
                leadingIcon = { Icon(LyraIcons.Info, null, tint = colors.secondaryText) },
                onClick = { navController.navigateSafely(Screen.SettingsCategory.createRoute("licenses")) },
                trailingIcon = { SettingsChevron() },
            )
        }
    }

    if (showSevenTapsReveal) {
        SevenTapsRevealOverlay(
            onDismiss = { showSevenTapsReveal = false },
            onExplore = {
                showSevenTapsReveal = false
                navController.navigateToTopLevelSafely(Screen.Home.route)
            },
        )
    }
}
