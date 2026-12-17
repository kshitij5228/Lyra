package app.lyra.music.ui.player

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.mediarouter.media.MediaRouter
import app.lyra.music.R
import app.lyra.music.data.audioFormatName
import app.lyra.music.playback.AudioOutputRouteKind
import app.lyra.music.playback.AudioPipeline
import app.lyra.music.playback.AudioPipelineInspector
import app.lyra.music.playback.EqualizerRuntime
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraDivider
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.components.LyraModalSheet
import app.lyra.music.ui.state.PlayerViewModelPlaybackFacade
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyraCastSheet(
    playbackFacade: PlayerViewModelPlaybackFacade,
    onOpenAudioPipeline: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    val routes by playbackFacade.castRoutes.collectAsStateWithLifecycle()
    val selectedRoute by playbackFacade.selectedRoute.collectAsStateWithLifecycle()
    val routeVolume by playbackFacade.routeVolume.collectAsStateWithLifecycle()
    val isRefreshing by playbackFacade.isRefreshingRoutes.collectAsStateWithLifecycle()
    val isWifiEnabled by playbackFacade.isWifiEnabled.collectAsStateWithLifecycle()
    val isBluetoothEnabled by playbackFacade.isBluetoothEnabled.collectAsStateWithLifecycle()
    val bluetoothName by playbackFacade.bluetoothName.collectAsStateWithLifecycle()
    val bluetoothDevices by playbackFacade.bluetoothAudioDeviceStates.collectAsStateWithLifecycle()
    val isRemotePlaybackActive by playbackFacade.isRemotePlaybackActive.collectAsStateWithLifecycle()
    val isCastConnecting by playbackFacade.isCastConnecting.collectAsStateWithLifecycle()
    val trackVolume by playbackFacade.trackVolume.collectAsStateWithLifecycle()

    val requiredPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_SCAN)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.R) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }
    }

    var missingPermissions by remember {
        mutableStateOf(missingPermissions(context, requiredPermissions))
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        missingPermissions = missingPermissions(context, requiredPermissions)
        if (missingPermissions.isEmpty()) {
            playbackFacade.refreshCastRoutes()
            playbackFacade.refreshLocalConnectionInfo(refreshBluetoothDevices = true)
        }
    }

    LaunchedEffect(missingPermissions.isEmpty()) {
        if (missingPermissions.isEmpty()) {
            playbackFacade.refreshCastRoutes()
            playbackFacade.refreshLocalConnectionInfo(refreshBluetoothDevices = true)
        }
    }

    DisposableEffect(playbackFacade) {
        onDispose {
            playbackFacade.stopCastDiscovery()
        }
    }

    val activeBluetoothName = bluetoothName?.trim()?.takeIf { name ->
        name.isNotEmpty() && bluetoothDevices.any { it.name.trim() == name }
    }

    val remoteRoute = selectedRoute?.takeIf { isRemotePlaybackActive && !it.isDefault }
    val activeTitle = when {
        remoteRoute != null -> remoteRoute.name
        isBluetoothEnabled && !activeBluetoothName.isNullOrEmpty() -> activeBluetoothName
        else -> stringResource(R.string.cast_this_phone)
    }

    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.cast_title_connect),
        subtitle = if (remoteRoute != null) {
            if (isCastConnecting) stringResource(R.string.cast_connecting) else stringResource(R.string.cast_connected)
        } else {
            stringResource(R.string.cast_local_playback)
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.pageGutter)
                .padding(bottom = spacing.space6),
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            if (missingPermissions.isNotEmpty()) {
                LyraCard(
                    shape = LyraShapes.Card,
                    containerColor = colors.surfaceLow,
                    borderColor = colors.hairline,
                    showHairline = true,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(spacing.space4),
                        verticalArrangement = Arrangement.spacedBy(spacing.space2),
                    ) {
                        Text(
                            text = stringResource(R.string.cast_perm_title),
                            style = typography.titleCard,
                            color = colors.primaryText,
                        )
                        Text(
                            text = stringResource(R.string.cast_perm_body),
                            style = typography.bodySecondary,
                            color = colors.secondaryText,
                        )
                        LyraButton(
                            text = stringResource(R.string.cast_allow_access),
                            onClick = { launcher.launch(missingPermissions.toTypedArray()) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                // Active device & volume card
                LyraCard(
                    shape = LyraShapes.Card,
                    containerColor = colors.surfaceLow,
                    borderColor = colors.hairline,
                    showHairline = true,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(spacing.space4),
                        verticalArrangement = Arrangement.spacedBy(spacing.space2),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                        ) {
                            Icon(
                                imageVector = when {
                                    remoteRoute != null -> LyraIcons.Tv
                                    activeBluetoothName != null -> LyraIcons.Headphones
                                    else -> LyraIcons.Phone
                                },
                                contentDescription = null,
                                tint = colors.interactiveAccent,
                                modifier = Modifier.size(24.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = activeTitle,
                                    style = typography.titleCard,
                                    color = colors.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = if (remoteRoute != null) {
                                        stringResource(R.string.cast_subtitle_session)
                                    } else if (activeBluetoothName != null) {
                                        stringResource(R.string.cast_bluetooth_audio)
                                    } else {
                                        stringResource(R.string.cast_local_playback)
                                    },
                                    style = typography.bodySecondary,
                                    color = colors.secondaryText,
                                )
                            }
                            if (remoteRoute != null) {
                                LyraButton(
                                    text = stringResource(R.string.cast_disconnect),
                                    onClick = {
                                        playbackFacade.disconnectCast()
                                        onDismiss()
                                    },
                                    style = LyraButtonStyle.Outlined,
                                    size = LyraButtonSize.Compact,
                                )
                            }
                        }

                        val volumeFraction = if (remoteRoute != null) {
                            val maxVol = remoteRoute.volumeMax.coerceAtLeast(1)
                            (routeVolume.toFloat() / maxVol.toFloat()).coerceIn(0f, 1f)
                        } else {
                            trackVolume.coerceIn(0f, 1f)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                        ) {
                            Icon(
                                imageVector = LyraIcons.VolumeUp,
                                contentDescription = null,
                                tint = colors.secondaryText,
                                modifier = Modifier.size(18.dp),
                            )
                            Slider(
                                value = volumeFraction,
                                onValueChange = { fraction ->
                                    if (remoteRoute != null) {
                                        val maxVol = remoteRoute.volumeMax.coerceAtLeast(1)
                                        playbackFacade.setRouteVolume((fraction * maxVol).roundToInt())
                                    } else {
                                        playbackFacade.setTrackVolume(fraction)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                colors = SliderDefaults.colors(
                                    thumbColor = colors.interactiveAccent,
                                    activeTrackColor = colors.interactiveAccent,
                                    inactiveTrackColor = colors.dockTrack,
                                ),
                            )
                        }
                    }
                }

                // Connectivity status & refresh row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    LyraButton(
                        text = if (isWifiEnabled) stringResource(R.string.cast_wifi_on) else stringResource(R.string.cast_wifi_off),
                        onClick = {
                            context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        },
                        style = LyraButtonStyle.Outlined,
                        size = LyraButtonSize.Compact,
                        leadingIcon = LyraIcons.Wifi,
                        modifier = Modifier.weight(1f),
                    )
                    LyraButton(
                        text = if (isBluetoothEnabled) stringResource(R.string.cast_bt_on) else stringResource(R.string.cast_bt_off),
                        onClick = {
                            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        },
                        style = LyraButtonStyle.Outlined,
                        size = LyraButtonSize.Compact,
                        leadingIcon = LyraIcons.Bluetooth,
                        modifier = Modifier.weight(1f),
                    )
                    LyraIconButton(
                        icon = LyraIcons.Refresh,
                        contentDescription = stringResource(R.string.cast_cd_refresh_devices),
                        onClick = {
                            playbackFacade.refreshCastRoutes()
                            playbackFacade.refreshLocalConnectionInfo(refreshBluetoothDevices = true)
                        },
                        containerColor = colors.surface,
                        contentColor = colors.primaryText,
                        visualSize = 38.dp,
                    )
                }

                val castTargets = routes.filter { !it.isDefault }
                val cleanBluetooth = bluetoothDevices.map { it.copy(name = it.name.trim()) }.filter { it.name.isNotEmpty() }

                LyraCard(
                    shape = LyraShapes.Card,
                    containerColor = colors.surfaceLow,
                    borderColor = colors.hairline,
                    showHairline = true,
                ) {
                    if (isRefreshing) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(spacing.space3),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = colors.interactiveAccent,
                            )
                            Text(
                                text = stringResource(R.string.cast_scanning_nearby),
                                style = typography.bodySecondary,
                                color = colors.secondaryText,
                            )
                        }
                    }

                    var hadRow = false
                    castTargets.forEach { route ->
                        if (hadRow) LyraDivider(insetStart = 52.dp)
                        hadRow = true
                        val isSelected = selectedRoute?.id == route.id
                        val stateText = when {
                            isSelected && isCastConnecting -> stringResource(R.string.cast_connecting)
                            isSelected -> stringResource(R.string.cast_connected)
                            else -> stringResource(R.string.cast_status_available_connect)
                        }
                        SheetActionRow(
                            icon = when (route.deviceType) {
                                MediaRouter.RouteInfo.DEVICE_TYPE_TV -> LyraIcons.Tv
                                MediaRouter.RouteInfo.DEVICE_TYPE_REMOTE_SPEAKER -> LyraIcons.Speaker
                                else -> LyraIcons.Cast
                            },
                            title = route.name,
                            subtitle = stateText,
                            selected = isSelected,
                            onClick = { playbackFacade.selectRoute(route) },
                        )
                    }

                    if (isBluetoothEnabled) {
                        cleanBluetooth.forEach { bt ->
                            if (hadRow) LyraDivider(insetStart = 52.dp)
                            hadRow = true
                            val connected = bt.name == activeBluetoothName
                            SheetActionRow(
                                icon = LyraIcons.Headphones,
                                title = bt.name,
                                subtitle = buildString {
                                    append(
                                        if (connected) {
                                            stringResource(R.string.cast_bt_connected)
                                        } else {
                                            stringResource(R.string.cast_status_available)
                                        }
                                    )
                                    bt.batteryPercent?.let { append(" · $it%") }
                                },
                                selected = connected,
                                onClick = {
                                    context.startActivity(
                                        Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                },
                            )
                        }
                    }

                    if (!hadRow && !isRefreshing) {
                        Text(
                            text = stringResource(R.string.cast_searching_hint),
                            style = typography.bodySecondary,
                            color = colors.secondaryText,
                            modifier = Modifier.padding(spacing.space4),
                        )
                    }
                }

                LyraButton(
                    text = stringResource(R.string.lyra_player_signal_path),
                    onClick = {
                        onDismiss()
                        onOpenAudioPipeline()
                    },
                    style = LyraButtonStyle.Outlined,
                    leadingIcon = LyraIcons.Waveform,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private fun missingPermissions(context: Context, permissions: List<String>): List<String> =
    permissions.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyraAudioPipelineSheet(onDismiss: () -> Unit) {
    val pipeline by AudioPipeline.current.collectAsStateWithLifecycle()
    val eq = EqualizerRuntime.manager
    val eqOn by eq.isEnabled.collectAsStateWithLifecycle()
    val eqPreset by eq.currentPresetName.collectAsStateWithLifecycle()
    val bassOn by eq.bassBoostEnabled.collectAsStateWithLifecycle()
    val bassStrength by eq.bassBoostStrength.collectAsStateWithLifecycle()
    val virtualizerOn by eq.virtualizerEnabled.collectAsStateWithLifecycle()
    val virtualizerStrength by eq.virtualizerStrength.collectAsStateWithLifecycle()
    val loudnessOn by eq.loudnessEnhancerEnabled.collectAsStateWithLifecycle()
    val loudnessStrength by eq.loudnessEnhancerStrength.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val spacing = LyraTheme.spacing

    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    var routeTick by remember { mutableIntStateOf(0) }
    DisposableEffect(audioManager) {
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) { routeTick++ }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) { routeTick++ }
        }
        audioManager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        onDispose { audioManager.unregisterAudioDeviceCallback(callback) }
    }

    val dash = "—"
    val off = stringResource(R.string.pipeline_off)
    val rateText: (Int) -> String = { hz -> "${"%.1f".format(Locale.ROOT, hz / 1000f).removeSuffix(".0")} kHz" }

    val routeInfo = remember(routeTick) { AudioPipelineInspector.probeRoute(audioManager) }
    val routeName = stringResource(routeInfo.kind.toStringRes())
    val mixerRateHz = remember(routeTick) { AudioPipelineInspector.probeMixerRateHz(audioManager) }
    val directSupported = remember(routeTick, pipeline.trackEncoding, pipeline.trackRateHz) {
        AudioPipelineInspector.probeDirectSupport(pipeline.trackEncoding, pipeline.trackRateHz)
    }

    val source = when (pipeline.sourceKind) {
        AudioPipeline.SourceKind.None -> dash
        AudioPipeline.SourceKind.YouTube -> stringResource(R.string.pipeline_source_youtube)
        AudioPipeline.SourceKind.Device -> stringResource(R.string.pipeline_source_device)
        AudioPipeline.SourceKind.Addon -> pipeline.addonName?.substringBefore(" · ")?.trim()
            ?.ifEmpty { null }
            ?.let { stringResource(R.string.pipeline_source_addon, it) } ?: dash
    }
    val codec = pipeline.mimeType?.let { audioFormatName(it.substringAfter('/')) }
    val container = pipeline.containerMimeType?.substringAfter('/')?.uppercase()?.takeIf { codec != null && it != codec }
    val format = codec?.let { if (container != null) "$it ($container)" else it } ?: dash
    val effectsOn = eqOn || bassOn || virtualizerOn || loudnessOn
    val verdict = when (AudioPipeline.alteration(pipeline, effectsOn)) {
        AudioPipeline.Alteration.None -> stringResource(R.string.pipeline_exact_yes)
        AudioPipeline.Alteration.Speed -> stringResource(R.string.pipeline_exact_speed)
        AudioPipeline.Alteration.Normalization -> stringResource(R.string.pipeline_exact_normalization)
        AudioPipeline.Alteration.Volume -> stringResource(R.string.pipeline_exact_volume)
        AudioPipeline.Alteration.Effects -> stringResource(R.string.pipeline_exact_effects)
        AudioPipeline.Alteration.DepthReduced -> stringResource(
            R.string.pipeline_exact_depth,
            AudioPipeline.bitsOf(pipeline.decodedEncoding) ?: 0,
            AudioPipeline.bitsOf(pipeline.trackEncoding) ?: 0,
        )
        AudioPipeline.Alteration.Resampled -> stringResource(R.string.pipeline_exact_resampled)
        AudioPipeline.Alteration.Unknown -> stringResource(R.string.pipeline_exact_unknown)
    }

    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.audio_pipeline),
        subtitle = stringResource(R.string.audio_pipeline_subtitle),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.pageGutter)
                .padding(bottom = spacing.space6),
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            PipelineSectionCard(title = stringResource(R.string.pipeline_track)) {
                PipelineKV(stringResource(R.string.pipeline_source), source)
                PipelineKV(stringResource(R.string.pipeline_format), format)
                PipelineKV(stringResource(R.string.pipeline_bit_depth), pipeline.sourceBitDepth?.let { "$it-bit" } ?: dash)
                PipelineKV(stringResource(R.string.pipeline_sample_rate), pipeline.sampleRateHz?.let(rateText) ?: dash)
                PipelineKV(stringResource(R.string.pipeline_bitrate), pipeline.bitrateKbps?.let { "$it kbps" } ?: dash)
            }

            PipelineSectionCard(title = stringResource(R.string.pipeline_decoder)) {
                PipelineKV(stringResource(R.string.pipeline_name), pipeline.decoderName ?: dash)
                PipelineKV(
                    stringResource(R.string.pipeline_output),
                    AudioPipeline.encodingName(pipeline.decodedEncoding)?.let { enc ->
                        pipeline.decodedRateHz?.let { "$enc / ${rateText(it)}" } ?: enc
                    } ?: dash,
                )
            }

            PipelineSectionCard(title = stringResource(R.string.pipeline_dsp)) {
                PipelineKV(stringResource(R.string.pipeline_pcm_format), AudioPipeline.encodingName(pipeline.trackEncoding) ?: dash)
                PipelineKV(stringResource(R.string.pipeline_equalizer), if (eqOn) eqPreset.ifBlank { dash } else off)
                PipelineKV(stringResource(R.string.pipeline_bass_boost), if (bassOn) "${bassStrength / 10}%" else off)
                PipelineKV(stringResource(R.string.pipeline_virtualizer), if (virtualizerOn) "${virtualizerStrength / 10}%" else off)
                PipelineKV(stringResource(R.string.pipeline_loudness), if (loudnessOn) "%+.1f dB".format(Locale.ROOT, loudnessStrength / 100f) else off)
                PipelineKV(stringResource(R.string.pipeline_speed), "%.2f×".format(Locale.ROOT, pipeline.speed))
                PipelineKV(stringResource(R.string.pipeline_bit_exact), verdict)
            }

            PipelineSectionCard(title = stringResource(R.string.pipeline_output_device)) {
                PipelineKV(stringResource(R.string.pipeline_device), routeInfo.productName ?: routeName)
                if (routeInfo.productName != null) PipelineKV(stringResource(R.string.pipeline_route), routeName)
                directSupported?.let {
                    PipelineKV(
                        stringResource(R.string.pipeline_direct),
                        stringResource(if (it) R.string.pipeline_direct_supported else R.string.pipeline_direct_unsupported),
                    )
                }
                PipelineKV(stringResource(R.string.pipeline_system_mixer), mixerRateHz?.let { "AudioFlinger ${rateText(it)}" } ?: dash)
            }
        }
    }
}

private fun AudioOutputRouteKind.toStringRes(): Int = when (this) {
    AudioOutputRouteKind.SPEAKER -> R.string.pipeline_route_speaker
    AudioOutputRouteKind.WIRED -> R.string.pipeline_route_wired
    AudioOutputRouteKind.BLUETOOTH -> R.string.pipeline_route_bluetooth
    AudioOutputRouteKind.USB -> R.string.pipeline_route_usb
    AudioOutputRouteKind.HDMI -> R.string.pipeline_route_hdmi
    AudioOutputRouteKind.OTHER -> R.string.pipeline_route_other
}

@Composable
private fun PipelineSectionCard(title: String, content: @Composable () -> Unit) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraCard(
        shape = LyraShapes.Card,
        containerColor = colors.surfaceLow,
        borderColor = colors.hairline,
        showHairline = true,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.space3),
            verticalArrangement = Arrangement.spacedBy(spacing.space2),
        ) {
            Text(
                text = title,
                style = typography.studioLabel.copy(fontWeight = FontWeight.SemiBold),
                color = colors.interactiveAccent,
            )
            content()
        }
    }
}

@Composable
private fun PipelineKV(label: String, value: String) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = typography.bodySecondary,
            color = colors.secondaryText,
        )
        Text(
            text = value,
            style = typography.bodyPrimary.copy(fontWeight = FontWeight.Medium),
            color = colors.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}
