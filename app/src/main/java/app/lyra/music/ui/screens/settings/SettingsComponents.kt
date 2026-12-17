package app.lyra.music.ui.screens.settings

import app.lyra.music.ui.theme.LyraIcons
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import app.lyra.music.ui.utils.LocalAppHapticsConfig
import app.lyra.music.ui.utils.performAppCompatHapticFeedback
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.ui.graphics.luminance
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.sp
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import app.lyra.music.R
import app.lyra.music.data.model.Song
import app.lyra.music.data.model.Album
import app.lyra.music.data.model.Artist
import app.lyra.music.data.model.Playlist
import app.lyra.music.ui.viewmodel.ColorSchemePair
import app.lyra.music.ui.viewmodel.PlayerViewModel
import app.lyra.music.ui.components.SmartImage
import app.lyra.music.ui.components.ShimmerBox
import app.lyra.music.ui.components.AutoScrollingTextOnDemand
import app.lyra.music.ui.components.subcomps.AutoSizingTextToFill
import app.lyra.music.ui.components.subcomps.TightWrapText
import app.lyra.music.ui.components.MiniPlayerHeight
import app.lyra.music.utils.formatDuration
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraDialog
import app.lyra.music.ui.components.LyraModalSheet
import app.lyra.music.ui.components.LyraSwitch
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme


private val LocalInsideSettingsSection = androidx.compose.runtime.staticCompositionLocalOf { false }

/** Small grey heading over a settings group, inset to line up with the rows' text. */
@Composable
fun SettingsSection(
    title: String?,
    icon: @Composable () -> Unit = {},
    footer: String? = null,
    content: @Composable () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    Column(modifier = Modifier.padding(top = if (title != null) spacing.space2 else 0.dp)) {
        if (title != null) Text(
            text = title.uppercase(),
            style = typography.studioLabel,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.6.sp,
            color = colors.secondaryText,
            modifier = Modifier.padding(start = spacing.space1, bottom = spacing.space2),
        )
        CompositionLocalProvider(LocalInsideSettingsSection provides true) {
            LyraSettingsGroupedList { content() }
        }
        if (footer != null) SettingsFootnote(footer, Modifier.padding(top = spacing.space1))
    }
}

/** Compact LYRA settings group with inset rules and the existing row semantics. */
@Composable
private fun LyraSettingsGroupedList(content: @Composable () -> Unit) {
    val colors = LyraTheme.colors
    val spacing = LyraTheme.spacing
    val shape = LyraShapes.Card
    val density = androidx.compose.ui.platform.LocalDensity.current
    val ruleInset = spacing.space3 + SettingsTileSize + spacing.space3
    androidx.compose.ui.layout.SubcomposeLayout(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceLow)
            .border(spacing.hairline, colors.hairline, shape),
    ) { constraints ->
        val width = constraints.maxWidth
        val rowConstraints = constraints.copy(
            minWidth = width,
            maxWidth = width,
            minHeight = 0,
            maxHeight = androidx.compose.ui.unit.Constraints.Infinity,
        )
        val rows = subcompose("lyraSettingsRows") {
            content()
        }.map { it.measure(rowConstraints) }.filter { it.height > 0 }
        val inset = with(density) { ruleInset.roundToPx() }
        val ruleWidth = (width - inset).coerceAtLeast(0)
        val rules = subcompose("lyraSettingsRules") {
            repeat((rows.size - 1).coerceAtLeast(0)) {
                Box(Modifier.fillMaxWidth().height(spacing.hairline).background(colors.hairline))
            }
        }.map { it.measure(androidx.compose.ui.unit.Constraints.fixedWidth(ruleWidth)) }
        val totalHeight = rows.sumOf { it.height }
        layout(width, totalHeight.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            var y = 0
            rows.forEachIndexed { index, row ->
                row.placeRelative(0, y)
                y += row.height
                rules.getOrNull(index)?.placeRelative(inset, y - rules[index].height)
            }
        }
    }
}

/** Short grey note under a settings group, the way grouped lists explain themselves. */
@Composable
fun SettingsFootnote(text: String, modifier: Modifier = Modifier) {
    val typography = LyraTheme.typography
    val colors = LyraTheme.colors
    Text(
        text = text,
        style = typography.bodySecondary,
        color = colors.secondaryText,
        modifier = modifier.padding(horizontal = LyraTheme.spacing.space2).padding(top = LyraTheme.spacing.space1),
    )
}

private val SettingsTileSize = 30.dp
private val SettingsRowMinHeight = 48.dp

@Composable
private fun SettingsCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    if (LocalInsideSettingsSection.current) {
        val clickedModifier = if (onClick != null) modifier.clickable(onClick = onClick) else modifier
        Column(modifier = clickedModifier) { content() }
    } else {
        LyraCard(modifier = modifier, onClick = onClick) { content() }
    }
}

/**
 * A row's icon, plain on the row, in a fixed-width slot so
 * every row's text starts on the same line. Pictures such as avatars fill the slot.
 */
@Composable
fun SettingsIconTile(content: @Composable () -> Unit) {
    Box(Modifier.size(SettingsTileSize), contentAlignment = Alignment.Center) { content() }
}

/** The one settings row: icon, title over an optional short note, and what sits on its end. */
@Composable
internal fun SettingsRow(
    title: String,
    subtitle: String?,
    leadingIcon: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    titleColor: Color = LyraTheme.colors.primaryText,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val dim = if (enabled) 1f else 0.42f
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val compact = app.lyra.music.ui.components.LocalCompactLists.current
    val rowMinHeight = if (compact) 40.dp else 54.dp
    val verticalPad = if (compact) 3.dp else 8.dp
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = rowMinHeight)
            .padding(horizontal = spacing.space3, vertical = verticalPad),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.space3),
    ) {
        if (leadingIcon != null) {
            Box(Modifier.graphicsLayer { alpha = dim }) { SettingsIconTile { leadingIcon() } }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = typography.bodyPrimary,
                color = titleColor.copy(alpha = titleColor.alpha * dim),
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = typography.bodySecondary,
                    color = colors.secondaryText.copy(alpha = dim),
                )
            }
        }
        trailing()
    }
}

/** The grey chevron that ends a row which opens something. */
@Composable
fun SettingsChevron() {
    val colors = LyraTheme.colors
    Icon(
        imageVector = LyraIcons.ChevronRight,
        contentDescription = null,
        tint = colors.secondaryText,
        modifier = Modifier.size(20.dp),
    )
}

@Composable
fun SettingsItem(
        title: String,
        subtitle: String,
        leadingIcon: @Composable () -> Unit,
        trailingIcon: @Composable () -> Unit = {},
        onClick: () -> Unit,
        titleColor: Color = Color.Unspecified,
) {
    SettingsCard(modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        SettingsRow(
            title = title,
            subtitle = subtitle,
            leadingIcon = leadingIcon,
            titleColor = titleColor.takeOrElse { LyraTheme.colors.primaryText },
        ) { trailingIcon() }
    }
}

@Composable
fun SwitchSettingItem(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    leadingIcon: @Composable (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    val view = LocalView.current
    val appHapticsConfig = LocalAppHapticsConfig.current
    val colors = LyraTheme.colors
    val toggle = { newValue: Boolean ->
        if (enabled) {
            performAppCompatHapticFeedback(view, appHapticsConfig, HapticFeedbackConstantsCompat.CLOCK_TICK)
            onCheckedChange(newValue)
        }
    }

    SettingsCard(modifier = Modifier.fillMaxWidth()) {
        SettingsRow(
            title = title,
            subtitle = subtitle,
            leadingIcon = leadingIcon,
            enabled = enabled,
            titleColor = colors.primaryText,
            modifier = Modifier.clickable(enabled = enabled) { toggle(!checked) },
        ) {
            LyraSwitch(
                checked = checked,
                onCheckedChange = { toggle(it) },
                enabled = enabled,
            )
        }
    }
}

/**
 * A choice row: the current value in grey at its end with a chevron, and a sheet of the options
 * as one grouped list where a checkmark marks the chosen one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemeSelectorItem(
    label: String,
    description: String,
    options: Map<String, String>,
    selectedKey: String,
    onSelectionChanged: (String) -> Unit,
    leadingIcon: @Composable () -> Unit,
) {
    var showSheet by remember { mutableStateOf(false) }
    val selectedOption = options[selectedKey] ?: selectedKey
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography

    SettingsCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = { showSheet = true },
    ) {
        // Title and value only; the description is the note under the options in the sheet.
        SettingsRow(title = label, subtitle = null, leadingIcon = leadingIcon, titleColor = colors.primaryText) {
            Text(
                text = selectedOption,
                style = typography.bodySecondary,
                color = colors.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 150.dp),
            )
            SettingsChevron()
        }
    }

    if (showSheet) {
        SettingsOptionsSheet(
            title = label,
            note = description,
            options = options,
            selectedKey = selectedKey,
            onSelect = { key ->
                onSelectionChanged(key)
                showSheet = false
            },
            onDismiss = { showSheet = false },
        )
    }
}

/** A sheet of mutually exclusive options: centred title, one grouped list, a checkmark on the choice. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsOptionsSheet(
    title: String,
    options: Map<String, String>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    note: String? = null,
    details: Map<String, String> = emptyMap(),
) {
    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = title,
        subtitle = note,
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = LyraTheme.spacing.pageGutter)
                .padding(bottom = LyraTheme.spacing.space4)
        ) {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                LyraSettingsGroupedList {
                    options.forEach { (key, optionLabel) ->
                        val isSelected = key == selectedKey
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = SettingsRowMinHeight)
                                .clickable { onSelect(key) }
                                .padding(horizontal = LyraTheme.spacing.space3, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = optionLabel,
                                    style = LyraTheme.typography.bodyPrimary,
                                    color = LyraTheme.colors.primaryText,
                                )
                                details[key]?.let {
                                    Text(it, style = LyraTheme.typography.bodySecondary, color = LyraTheme.colors.secondaryText)
                                }
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = LyraIcons.Check,
                                    contentDescription = stringResource(R.string.common_selected),
                                    tint = LyraTheme.colors.interactiveAccent,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SliderSettingsItem(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (() -> Unit)? = null,
    valueText: (Float) -> String,
    enabled: Boolean = true,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    SettingsCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(start = spacing.space3, end = spacing.space3, top = spacing.space3, bottom = spacing.space1)) {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = label,
                    modifier = Modifier.weight(1f),
                    style = typography.bodyPrimary,
                    color = if (enabled) colors.primaryText else colors.tertiaryText,
                )
                Spacer(modifier = Modifier.width(spacing.space2))
                Text(
                    text = valueText(value),
                    style = typography.studioTimecode,
                    color = if (enabled) colors.interactiveAccent else colors.tertiaryText,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Slider(
                value = value,
                onValueChange = onValueChange,
                onValueChangeFinished = onValueChangeFinished,
                valueRange = valueRange,
                steps = steps,
                enabled = enabled,
                colors = SliderDefaults.colors(
                    thumbColor = colors.interactiveAccent,
                    activeTrackColor = colors.interactiveAccent,
                    inactiveTrackColor = colors.surfaceHighest,
                    activeTickColor = colors.onInteractiveAccent,
                    inactiveTickColor = colors.outlineStrong,
                    disabledThumbColor = colors.tertiaryText,
                    disabledActiveTrackColor = colors.surfaceHigh,
                    disabledInactiveTrackColor = colors.surface,
                ),
            )
        }
    }
}

/**
 * A row with an action: the action is a tinted word at the row's end; with a second action both
 * sit under the text, end-aligned, so neither crowds the title.
 */
@Composable
fun ActionSettingsItem(
    title: String,
    subtitle: String,
    icon: @Composable () -> Unit,
    primaryActionLabel: String,
    onPrimaryAction: () -> Unit,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    enabled: Boolean = true
) {
    val twoActions = secondaryActionLabel != null && onSecondaryAction != null
    SettingsCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            SettingsRow(title = title, subtitle = subtitle, leadingIcon = icon) {
                if (!twoActions) {
                    LyraButton(
                        text = primaryActionLabel,
                        onClick = onPrimaryAction,
                        enabled = enabled,
                        size = LyraButtonSize.Compact,
                        style = LyraButtonStyle.Tonal,
                    )
                }
            }
            if (twoActions) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = LyraTheme.spacing.pageGutter + SettingsTileSize + LyraTheme.spacing.space3, end = LyraTheme.spacing.pageGutter, bottom = LyraTheme.spacing.space3),
                    horizontalArrangement = Arrangement.spacedBy(LyraTheme.spacing.space2),
                ) {
                    LyraButton(
                        text = primaryActionLabel,
                        onClick = onPrimaryAction,
                        enabled = enabled,
                        modifier = Modifier.weight(1f),
                        size = LyraButtonSize.Compact,
                        style = LyraButtonStyle.Tonal,
                    )
                    LyraButton(
                        text = secondaryActionLabel!!,
                        onClick = onSecondaryAction!!,
                        enabled = enabled,
                        modifier = Modifier.weight(1f),
                        size = LyraButtonSize.Compact,
                        style = LyraButtonStyle.Outlined,
                    )
                }
            }
        }
    }
}


/** Semantic error color for destructive actions such as signing out. */
val SettingsDestructiveRed: Color
    @Composable @androidx.compose.runtime.ReadOnlyComposable
    get() = LyraTheme.colors.error

/** A centred red row for actions that end something, such as signing out, set apart at the end of a page. */
@Composable
fun SettingsDestructiveRow(text: String, onClick: () -> Unit) {
    SettingsCard(modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = SettingsRowMinHeight)
                .padding(horizontal = LyraTheme.spacing.pageGutter),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = LyraTheme.typography.bodyPrimary,
                fontWeight = FontWeight.Medium,
                color = SettingsDestructiveRed,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Asks before an action that cannot be taken back; [confirm] is drawn in red. */
@Composable
fun SettingsConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    LyraDialog(
        title = title,
        body = text,
        confirmLabel = confirm,
        onConfirm = { onDismiss(); onConfirm() },
        onDismissRequest = onDismiss,
        dismissLabel = stringResource(R.string.common_cancel),
        destructive = true,
    )
}

/** An account at the top of a page: a large round picture, the name and what it is, opening [onClick]. */
@Composable
fun SettingsAccountRow(title: String, subtitle: String, picture: @Composable () -> Unit, onClick: (() -> Unit)?, trailing: @Composable RowScope.() -> Unit = { SettingsChevron() }) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    SettingsCard(modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 72.dp)
                .padding(horizontal = spacing.pageGutter, vertical = spacing.space3),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceHigh),
                contentAlignment = Alignment.Center,
            ) { picture() }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = typography.titleCompact,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            trailing()
        }
    }
}

private fun <T, R> StateFlow<T>.snapshotAndDistinctFlow(selector: (T) -> R): Pair<R, Flow<R>> =
    selector(value) to map(selector).distinctUntilChanged()

/**
 * Observes a single slice of [StateFlow] in composition while sampling the initial snapshot
 * outside the `@Composable` call site so configuration/lifecycle collection avoids reading
 * `StateFlow.value` inside composition.
 */
@Composable
internal fun <T, R> StateFlow<T>.collectSelectedAsState(selector: (T) -> R): State<R> {
    val (initial, flow) = remember(this) { snapshotAndDistinctFlow(selector) }
    return flow.collectAsStateWithLifecycle(initialValue = initial)
}
