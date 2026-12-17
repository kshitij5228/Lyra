package app.lyra.music.ui.screens.equalizer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.lyra.music.R
import app.lyra.music.data.equalizer.EqualizerPreset
import app.lyra.music.ui.state.EqualizerViewModelFacade
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraDivider
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.components.LyraModalSheet
import app.lyra.music.ui.components.LyraSwitch
import app.lyra.music.ui.components.LyraSwitchRow
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.player.LyraPlayerSubHeader
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import java.util.Locale
import kotlin.math.roundToInt

private const val EQ_GAIN_MIN = -15
private const val EQ_GAIN_MAX = 15

internal fun lyraClampBandGainDb(level: Int): Int = level.coerceIn(EQ_GAIN_MIN, EQ_GAIN_MAX)

internal fun lyraHardwareBandLevels(
    bandLevels: List<Int>,
    hardwareBandCount: Int,
): List<Int> {
    if (hardwareBandCount <= 0) return emptyList()
    if (bandLevels.isEmpty()) return List(hardwareBandCount) { 0 }
    if (hardwareBandCount == bandLevels.size) return bandLevels.map(::lyraClampBandGainDb)
    val ratio = bandLevels.size.toFloat() / hardwareBandCount.toFloat()
    return List(hardwareBandCount) { hwIdx ->
        val start = (hwIdx * ratio).toInt().coerceIn(0, bandLevels.lastIndex)
        val end = ((hwIdx + 1) * ratio).toInt().coerceIn(start + 1, bandLevels.size)
        val avg = bandLevels.subList(start, end).average()
        lyraClampBandGainDb(avg.roundToInt())
    }
}

internal fun lyraFormatFrequencyHz(hz: Int): String {
    if (hz < 1000) return "$hz Hz"
    val khz = hz / 1000f
    return if (hz % 1000 == 0) {
        "${hz / 1000} kHz"
    } else {
        "${String.format(Locale.US, "%.1f", khz).removeSuffix(".0")} kHz"
    }
}

private fun formatPresetTitle(preset: EqualizerPreset, customLabel: String): String {
    if (preset.name == "custom") return customLabel
    if (preset.isCustom) return preset.displayName
    return preset.displayName
        .lowercase(Locale.ROOT)
        .split(' ')
        .joinToString(" ") { part ->
            part.replaceFirstChar { ch -> ch.titlecase(Locale.ROOT) }
        }
}

@Composable
internal fun LyraEqualizerScreen(
    navController: NavController,
    equalizerFacade: EqualizerViewModelFacade,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    val uiState by equalizerFacade.uiState.collectAsStateWithLifecycle()
    val systemVolume by equalizerFacade.systemVolume.collectAsStateWithLifecycle()
    val activeAudioSessionId by equalizerFacade.activeAudioSessionId.collectAsStateWithLifecycle()

    val hardwareFrequencies = remember(activeAudioSessionId, uiState.isEnabled) {
        equalizerFacade.hardwareBandFrequenciesHz()
    }
    val bandLevels = remember(uiState.bandLevels, hardwareFrequencies.size) {
        lyraHardwareBandLevels(uiState.bandLevels, hardwareFrequencies.size)
    }

    var presetDropdownExpanded by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var renamingPreset by remember { mutableStateOf<EqualizerPreset?>(null) }
    var showCustomPresetsSheet by remember { mutableStateOf(false) }
    var showReorderPresetsSheet by remember { mutableStateOf(false) }

    val customLabel = stringResource(R.string.lyra_eq_custom_option)
    val currentPresetLabel = formatPresetTitle(uiState.currentPreset, customLabel)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(if (LyraTheme.isMidnight) Color.Transparent else colors.canvas)
            .windowInsetsPadding(WindowInsets.statusBars)
            .navigationBarsPadding(),
    ) {
        LyraPlayerSubHeader(
            title = stringResource(R.string.lyra_player_action_equalizer),
            onBack = { navController.navigateUp() },
            trailingContent = {
                LyraSwitch(
                    checked = uiState.isEnabled,
                    onCheckedChange = { equalizerFacade.setEnabled(it) },
                )
            },
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(
                start = spacing.pageGutter,
                end = spacing.pageGutter,
                top = spacing.space2,
                bottom = contentPadding.calculateBottomPadding() + spacing.space6,
            ),
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            // Preset Selector Card
            item {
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
                            text = stringResource(R.string.lyra_eq_preset_label),
                            style = typography.studioLabel,
                            color = colors.secondaryText,
                        )

                        Box(modifier = Modifier.fillMaxWidth()) {
                            Surface(
                                onClick = { presetDropdownExpanded = true },
                                shape = LyraShapes.Control,
                                color = colors.surface,
                                border = BorderStroke(spacing.hairline, colors.hairline),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 46.dp),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = spacing.space3, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = currentPresetLabel,
                                        style = typography.titleCompact.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Icon(
                                        imageVector = LyraIcons.Sort,
                                        contentDescription = stringResource(R.string.equalizer_presets_cd),
                                        tint = colors.secondaryText,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }

                            DropdownMenu(
                                expanded = presetDropdownExpanded,
                                onDismissRequest = { presetDropdownExpanded = false },
                                containerColor = colors.surfaceLow,
                            ) {
                                val menuPresets = uiState.allAvailablePresets
                                menuPresets.forEach { preset ->
                                    val selected = uiState.currentPreset.name == preset.name
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = formatPresetTitle(preset, customLabel),
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            )
                                        },
                                        trailingIcon = if (selected) {
                                            {
                                                Icon(
                                                    imageVector = LyraIcons.Check,
                                                    contentDescription = null,
                                                    tint = colors.interactiveAccent,
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                        onClick = {
                                            presetDropdownExpanded = false
                                            equalizerFacade.selectPreset(preset)
                                        },
                                        colors = MenuDefaults.itemColors(
                                            textColor = if (selected) colors.interactiveAccent else colors.primaryText,
                                        ),
                                    )
                                }
                                LyraDivider()
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.equalizer_action_save_new)) },
                                    leadingIcon = { Icon(LyraIcons.Add, contentDescription = null) },
                                    onClick = {
                                        presetDropdownExpanded = false
                                        showSaveDialog = true
                                    },
                                    colors = MenuDefaults.itemColors(
                                        textColor = colors.primaryText,
                                        leadingIconColor = colors.secondaryText,
                                    ),
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.lyra_eq_preset_manager)) },
                                    leadingIcon = { Icon(LyraIcons.Tune, contentDescription = null) },
                                    onClick = {
                                        presetDropdownExpanded = false
                                        showCustomPresetsSheet = true
                                    },
                                    colors = MenuDefaults.itemColors(
                                        textColor = colors.primaryText,
                                        leadingIconColor = colors.secondaryText,
                                    ),
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.equalizer_edit_tab_title)) },
                                    leadingIcon = { Icon(LyraIcons.Pin, contentDescription = null) },
                                    onClick = {
                                        presetDropdownExpanded = false
                                        showReorderPresetsSheet = true
                                    },
                                    colors = MenuDefaults.itemColors(
                                        textColor = colors.primaryText,
                                        leadingIconColor = colors.secondaryText,
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            // 5-Band Vertical Sliders Card
            item {
                LyraCard(
                    shape = LyraShapes.Card,
                    containerColor = colors.surfaceLow,
                    borderColor = colors.hairline,
                    showHairline = true,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = spacing.space3, vertical = spacing.space4),
                        verticalArrangement = Arrangement.spacedBy(spacing.space4),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(if (uiState.isEnabled) 1f else 0.45f),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            hardwareFrequencies.forEachIndexed { idx, freqHz ->
                                val freqLabel = lyraFormatFrequencyHz(freqHz)
                                val bandGain = bandLevels.getOrElse(idx) { 0 }
                                LyraVerticalEqBand(
                                    frequencyLabel = freqLabel,
                                    level = bandGain,
                                    enabled = uiState.isEnabled,
                                    onLevelChange = { newLevel ->
                                        equalizerFacade.setHardwareBandLevel(
                                            hardwareBandIndex = idx,
                                            hardwareBandCount = hardwareFrequencies.size,
                                            level = newLevel,
                                        )
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        LyraButton(
                            text = stringResource(R.string.common_reset),
                            onClick = { equalizerFacade.selectPreset(EqualizerPreset.FLAT) },
                            style = LyraButtonStyle.Outlined,
                            leadingIcon = LyraIcons.Refresh,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            // Custom preset shortcuts row
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    LyraButton(
                        text = stringResource(R.string.equalizer_action_save_new),
                        onClick = { showSaveDialog = true },
                        style = LyraButtonStyle.Tonal,
                        size = LyraButtonSize.Compact,
                        leadingIcon = LyraIcons.Add,
                        modifier = Modifier.weight(1f),
                    )
                    LyraButton(
                        text = stringResource(R.string.lyra_eq_preset_manager),
                        onClick = { showCustomPresetsSheet = true },
                        style = LyraButtonStyle.Outlined,
                        size = LyraButtonSize.Compact,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Hardware Effects + System Volume Card
            item {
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Start,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.lyra_eq_hardware_effects),
                                style = typography.titleCompact.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.primaryText,
                            )
                        }

                        if (uiState.isBassBoostSupported) {
                            HardwareEffectSliderRow(
                                title = stringResource(R.string.equalizer_bass_boost),
                                enabled = uiState.bassBoostEnabled,
                                strength = uiState.bassBoostStrength,
                                onToggle = { equalizerFacade.setBassBoostEnabled(it) },
                                onStrengthChange = { equalizerFacade.setBassBoostStrength(it.roundToInt()) },
                            )
                        } else if (!uiState.isBassBoostDismissed) {
                            UnsupportedEffectRow(
                                title = stringResource(R.string.equalizer_bass_boost),
                                onDismiss = { equalizerFacade.setBassBoostDismissed(true) },
                            )
                        }

                        if (uiState.isVirtualizerSupported) {
                            LyraDivider()
                            HardwareEffectSliderRow(
                                title = stringResource(R.string.equalizer_virtualizer),
                                enabled = uiState.virtualizerEnabled,
                                strength = uiState.virtualizerStrength,
                                onToggle = { equalizerFacade.setVirtualizerEnabled(it) },
                                onStrengthChange = { equalizerFacade.setVirtualizerStrength(it.roundToInt()) },
                            )
                        } else if (!uiState.isVirtualizerDismissed) {
                            LyraDivider()
                            UnsupportedEffectRow(
                                title = stringResource(R.string.equalizer_virtualizer),
                                onDismiss = { equalizerFacade.setVirtualizerDismissed(true) },
                            )
                        }

                        if (uiState.isLoudnessEnhancerSupported) {
                            LyraDivider()
                            HardwareEffectSliderRow(
                                title = stringResource(R.string.equalizer_loudness),
                                enabled = uiState.loudnessEnhancerEnabled,
                                strength = uiState.loudnessEnhancerStrength,
                                onToggle = { equalizerFacade.setLoudnessEnhancerEnabled(it) },
                                onStrengthChange = { equalizerFacade.setLoudnessEnhancerStrength(it.roundToInt()) },
                            )
                        } else if (!uiState.isLoudnessDismissed) {
                            LyraDivider()
                            UnsupportedEffectRow(
                                title = stringResource(R.string.equalizer_loudness),
                                onDismiss = { equalizerFacade.setLoudnessDismissed(true) },
                            )
                        }

                        LyraDivider()
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.equalizer_volume),
                                    style = typography.bodyPrimary,
                                    color = colors.primaryText,
                                )
                                Text(
                                    text = "${(systemVolume.coerceIn(0f, 1f) * 100f).roundToInt()}%",
                                    style = typography.studioTimecode,
                                    color = colors.secondaryText,
                                )
                            }
                            Slider(
                                value = systemVolume.coerceIn(0f, 1f),
                                onValueChange = { equalizerFacade.setSystemVolume(it) },
                                colors = SliderDefaults.colors(
                                    thumbColor = colors.interactiveAccent,
                                    activeTrackColor = colors.interactiveAccent,
                                    inactiveTrackColor = colors.dockTrack,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSaveDialog) {
        LyraPresetNameDialog(
            title = stringResource(R.string.equalizer_presets_save_custom_title),
            subtitle = stringResource(R.string.equalizer_presets_save_custom_body),
            initialName = "",
            confirmLabel = stringResource(R.string.common_save),
            onConfirm = { newName ->
                equalizerFacade.saveCustomPreset(newName)
                showSaveDialog = false
            },
            onDismiss = { showSaveDialog = false },
        )
    }

    renamingPreset?.let { preset ->
        LyraPresetNameDialog(
            title = stringResource(R.string.equalizer_presets_rename_title),
            subtitle = null,
            initialName = preset.displayName,
            confirmLabel = stringResource(R.string.equalizer_action_rename),
            onConfirm = { newName ->
                equalizerFacade.renameCustomPreset(preset.name, newName)
                renamingPreset = null
            },
            onDismiss = { renamingPreset = null },
        )
    }

    if (showCustomPresetsSheet) {
        LyraCustomPresetsModalSheet(
            presets = uiState.customPresets,
            pinnedNames = uiState.pinnedPresetsNames,
            onSelect = { preset ->
                equalizerFacade.selectPreset(preset)
                showCustomPresetsSheet = false
            },
            onTogglePin = { equalizerFacade.togglePinPreset(it.name) },
            onRename = { preset -> renamingPreset = preset },
            onDelete = { equalizerFacade.deleteCustomPreset(it) },
            onDismiss = { showCustomPresetsSheet = false },
        )
    }

    if (showReorderPresetsSheet) {
        LyraReorderPresetsModalSheet(
            allPresets = uiState.allAvailablePresets,
            pinnedNames = uiState.pinnedPresetsNames,
            onSaveOrder = { equalizerFacade.updatePinnedPresetsOrder(it) },
            onResetOrder = { equalizerFacade.resetPinnedPresetsToDefault() },
            onDismiss = { showReorderPresetsSheet = false },
        )
    }
}

@Composable
private fun LyraVerticalEqBand(
    frequencyLabel: String,
    level: Int,
    enabled: Boolean,
    onLevelChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val haptics = LocalHapticFeedback.current

    val normalized = ((level - EQ_GAIN_MIN).toFloat() / (EQ_GAIN_MAX - EQ_GAIN_MIN).toFloat()).coerceIn(0f, 1f)
    var isDragging by remember { mutableStateOf(false) }
    var dragNormalized by remember { mutableFloatStateOf(normalized) }
    var lastHapticLevel by remember { mutableStateOf(level) }
    var heightPx by remember { mutableFloatStateOf(1f) }

    val visualNormalized = if (isDragging) dragNormalized else normalized
    val displayLevel = if (isDragging) {
        (EQ_GAIN_MIN + dragNormalized * (EQ_GAIN_MAX - EQ_GAIN_MIN)).roundToInt()
    } else {
        level
    }

    val upLabel = stringResource(R.string.lyra_eq_band_adjust_up, frequencyLabel)
    val downLabel = stringResource(R.string.lyra_eq_band_adjust_down, frequencyLabel)

    Column(
        modifier = modifier.padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Canvas(
            modifier = Modifier
                .width(42.dp)
                .height(176.dp)
                .onSizeChanged { if (it.height > 0) heightPx = it.height.toFloat() }
                .semantics {
                    progressBarRangeInfo = ProgressBarRangeInfo(displayLevel.toFloat(), EQ_GAIN_MIN.toFloat()..EQ_GAIN_MAX.toFloat())
                    customActions = listOf(
                        CustomAccessibilityAction(upLabel) {
                            if (!enabled) return@CustomAccessibilityAction false
                            onLevelChange((level + 1).coerceAtMost(EQ_GAIN_MAX))
                            true
                        },
                        CustomAccessibilityAction(downLabel) {
                            if (!enabled) return@CustomAccessibilityAction false
                            onLevelChange((level - 1).coerceAtLeast(EQ_GAIN_MIN))
                            true
                        },
                    )
                    setProgress { value ->
                        if (!enabled) return@setProgress false
                        onLevelChange(value.roundToInt().coerceIn(EQ_GAIN_MIN, EQ_GAIN_MAX))
                        true
                    }
                }
                .then(
                    if (enabled) {
                        Modifier
                            .pointerInput(heightPx) {
                                detectTapGestures { offset ->
                                    val pad = 10.dp.toPx()
                                    val usable = (heightPx - pad * 2f).coerceAtLeast(1f)
                                    val frac = (1f - ((offset.y - pad) / usable)).coerceIn(0f, 1f)
                                    val target = (EQ_GAIN_MIN + frac * (EQ_GAIN_MAX - EQ_GAIN_MIN)).roundToInt()
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onLevelChange(target)
                                }
                            }
                            .pointerInput(heightPx) {
                                detectDragGestures(
                                    onDragStart = { startOffset ->
                                        isDragging = true
                                        val pad = 10.dp.toPx()
                                        val usable = (heightPx - pad * 2f).coerceAtLeast(1f)
                                        dragNormalized = (1f - ((startOffset.y - pad) / usable)).coerceIn(0f, 1f)
                                        lastHapticLevel = level
                                    },
                                    onDragEnd = {
                                        val target = (EQ_GAIN_MIN + dragNormalized * (EQ_GAIN_MAX - EQ_GAIN_MIN)).roundToInt()
                                        onLevelChange(target)
                                        isDragging = false
                                    },
                                    onDragCancel = { isDragging = false },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        val pad = 10.dp.toPx()
                                        val usable = (heightPx - pad * 2f).coerceAtLeast(1f)
                                        dragNormalized = (1f - ((change.position.y - pad) / usable)).coerceIn(0f, 1f)
                                        val target = (EQ_GAIN_MIN + dragNormalized * (EQ_GAIN_MAX - EQ_GAIN_MIN)).roundToInt()
                                        if (target != lastHapticLevel) {
                                            lastHapticLevel = target
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onLevelChange(target)
                                        }
                                    },
                                )
                            }
                    } else {
                        Modifier
                    }
                ),
        ) {
            val centerX = size.width / 2f
            val pad = 10.dp.toPx()
            val topY = pad
            val bottomY = (size.height - pad).coerceAtLeast(topY)
            val trackLen = bottomY - topY
            val thumbY = bottomY - trackLen * visualNormalized
            val activeColor = if (enabled) colors.interactiveAccent else colors.tertiaryText

            // Full track background
            drawLine(
                color = colors.dockTrack,
                start = Offset(centerX, topY),
                end = Offset(centerX, bottomY),
                strokeWidth = 3.5.dp.toPx(),
                cap = StrokeCap.Round,
            )

            // Center 0dB reference tick
            val zeroY = bottomY - trackLen * 0.5f
            drawLine(
                color = colors.hairline,
                start = Offset(centerX - 6.dp.toPx(), zeroY),
                end = Offset(centerX + 6.dp.toPx(), zeroY),
                strokeWidth = 1.5.dp.toPx(),
                cap = StrokeCap.Round,
            )

            // Bottom-up filled level
            drawLine(
                color = activeColor,
                start = Offset(centerX, thumbY),
                end = Offset(centerX, bottomY),
                strokeWidth = 3.5.dp.toPx(),
                cap = StrokeCap.Round,
            )

            // Solid circular thumb
            drawCircle(
                color = activeColor,
                radius = if (isDragging) 8.dp.toPx() else 7.dp.toPx(),
                center = Offset(centerX, thumbY),
            )
        }

        Text(
            text = frequencyLabel,
            style = typography.studioTimecode.copy(
                letterSpacing = 0.sp,
            ),
            color = colors.secondaryText,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun HardwareEffectSliderRow(
    title: String,
    enabled: Boolean,
    strength: Float,
    onToggle: (Boolean) -> Unit,
    onStrengthChange: (Float) -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        LyraSwitchRow(
            title = title,
            subtitle = if (enabled) "${(strength.coerceIn(0f, 1000f) / 10f).roundToInt()}%" else null,
            checked = enabled,
            onCheckedChange = onToggle,
        )
        if (enabled) {
            Slider(
                value = strength.coerceIn(0f, 1000f),
                onValueChange = onStrengthChange,
                valueRange = 0f..1000f,
                modifier = Modifier.padding(horizontal = 4.dp),
                colors = SliderDefaults.colors(
                    thumbColor = colors.interactiveAccent,
                    activeTrackColor = colors.interactiveAccent,
                    inactiveTrackColor = colors.dockTrack,
                ),
            )
        }
    }
}

@Composable
private fun UnsupportedEffectRow(
    title: String,
    onDismiss: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = typography.bodyPrimary, color = colors.secondaryText)
            Text(
                text = stringResource(R.string.equalizer_effect_not_supported_device),
                style = typography.bodySecondary,
                color = colors.tertiaryText,
            )
        }
        LyraIconButton(
            icon = LyraIcons.Close,
            contentDescription = stringResource(R.string.common_dismiss),
            onClick = onDismiss,
            contentColor = colors.secondaryText,
            visualSize = 36.dp,
        )
    }
}

@Composable
private fun LyraPresetNameDialog(
    title: String,
    subtitle: String?,
    initialName: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    var text by remember(initialName) { mutableStateOf(initialName) }
    var isError by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        LyraCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.space5),
            shape = LyraShapes.Dialog,
            containerColor = colors.surfaceLow,
            borderColor = colors.hairline,
            showHairline = true,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(spacing.space5),
                verticalArrangement = Arrangement.spacedBy(spacing.space3),
            ) {
                Text(text = title, style = typography.headlineSection, color = colors.primaryText)
                if (!subtitle.isNullOrBlank()) {
                    Text(text = subtitle, style = typography.bodySecondary, color = colors.secondaryText)
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        isError = false
                    },
                    label = { Text(stringResource(R.string.equalizer_preset_name_placeholder)) },
                    singleLine = true,
                    isError = isError,
                    supportingText = if (isError) {
                        { Text(stringResource(R.string.equalizer_error_name_empty)) }
                    } else null,
                    modifier = Modifier.fillMaxWidth(),
                    shape = LyraShapes.Control,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.interactiveAccent,
                        unfocusedBorderColor = colors.hairline,
                        focusedTextColor = colors.primaryText,
                        unfocusedTextColor = colors.primaryText,
                    ),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    LyraButton(
                        text = stringResource(R.string.common_cancel),
                        onClick = onDismiss,
                        style = LyraButtonStyle.Outlined,
                        modifier = Modifier.weight(1f),
                    )
                    LyraButton(
                        text = confirmLabel,
                        onClick = {
                            val trimmed = text.trim()
                            if (trimmed.isEmpty()) isError = true else onConfirm(trimmed)
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LyraCustomPresetsModalSheet(
    presets: List<EqualizerPreset>,
    pinnedNames: List<String>,
    onSelect: (EqualizerPreset) -> Unit,
    onTogglePin: (EqualizerPreset) -> Unit,
    onRename: (EqualizerPreset) -> Unit,
    onDelete: (EqualizerPreset) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.equalizer_presets_saved_title),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.pageGutter)
                .padding(bottom = spacing.space6),
            verticalArrangement = Arrangement.spacedBy(spacing.space2),
        ) {
            if (presets.isEmpty()) {
                Text(
                    text = stringResource(R.string.equalizer_presets_empty),
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                    modifier = Modifier.padding(vertical = spacing.space4),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    itemsIndexed(
                        items = presets,
                        key = { _, p -> p.name },
                        contentType = { _, _ -> "eq_preset" },
                    ) { _, preset ->
                        val pinned = preset.name in pinnedNames
                        LyraCard(
                            shape = LyraShapes.Control,
                            containerColor = colors.surfaceLow,
                            borderColor = colors.hairline,
                            showHairline = true,
                            onClick = { onSelect(preset) },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = spacing.space3, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(spacing.space1),
                            ) {
                                Text(
                                    text = preset.displayName,
                                    style = typography.titleCompact,
                                    color = colors.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                LyraIconButton(
                                    icon = if (pinned) LyraIcons.Pin else LyraIcons.PinOutline,
                                    contentDescription = stringResource(
                                        if (pinned) R.string.equalizer_presets_cd_unpin else R.string.equalizer_presets_cd_pin,
                                    ),
                                    onClick = { onTogglePin(preset) },
                                    contentColor = if (pinned) colors.interactiveAccent else colors.secondaryText,
                                    visualSize = 36.dp,
                                )
                                LyraIconButton(
                                    icon = LyraIcons.Edit,
                                    contentDescription = stringResource(R.string.equalizer_presets_cd_rename),
                                    onClick = { onRename(preset) },
                                    contentColor = colors.secondaryText,
                                    visualSize = 36.dp,
                                )
                                LyraIconButton(
                                    icon = LyraIcons.Delete,
                                    contentDescription = stringResource(R.string.equalizer_presets_cd_delete),
                                    onClick = { onDelete(preset) },
                                    contentColor = colors.error,
                                    visualSize = 36.dp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LyraReorderPresetsModalSheet(
    allPresets: List<EqualizerPreset>,
    pinnedNames: List<String>,
    onSaveOrder: (List<String>) -> Unit,
    onResetOrder: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val customLabel = stringResource(R.string.lyra_eq_custom_option)

    var localOrder by remember(pinnedNames) { mutableStateOf(pinnedNames) }

    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.equalizer_manage_presets_title),
        subtitle = stringResource(R.string.equalizer_presets_drag_hint),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.pageGutter)
                .padding(bottom = spacing.space6),
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(spacing.space1),
            ) {
                itemsIndexed(
                    items = localOrder,
                    key = { _, name -> name },
                    contentType = { _, _ -> "eq_pinned_preset" },
                ) { idx, presetName ->
                    val preset = allPresets.find { it.name == presetName } ?: EqualizerPreset.fromName(presetName)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(LyraShapes.Control)
                            .background(colors.surfaceLow)
                            .padding(horizontal = spacing.space3, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = formatPresetTitle(preset, customLabel),
                            style = typography.bodyPrimary,
                            color = colors.primaryText,
                            modifier = Modifier.weight(1f),
                        )
                        LyraIconButton(
                            icon = LyraIcons.MoveUp,
                            contentDescription = stringResource(R.string.jam_move_up),
                            enabled = idx > 0,
                            onClick = {
                                if (idx > 0) {
                                    localOrder = localOrder.toMutableList().apply {
                                        val item = removeAt(idx)
                                        add(idx - 1, item)
                                    }
                                }
                            },
                            visualSize = 36.dp,
                        )
                        LyraIconButton(
                            icon = LyraIcons.MoveDown,
                            contentDescription = stringResource(R.string.jam_move_down),
                            enabled = idx < localOrder.lastIndex,
                            onClick = {
                                if (idx < localOrder.lastIndex) {
                                    localOrder = localOrder.toMutableList().apply {
                                        val item = removeAt(idx)
                                        add(idx + 1, item)
                                    }
                                }
                            },
                            visualSize = 36.dp,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.space2),
            ) {
                LyraButton(
                    text = stringResource(R.string.common_reset),
                    onClick = {
                        onResetOrder()
                        onDismiss()
                    },
                    style = LyraButtonStyle.Outlined,
                    modifier = Modifier.weight(1f),
                )
                LyraButton(
                    text = stringResource(R.string.common_save),
                    onClick = {
                        onSaveOrder(localOrder)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
