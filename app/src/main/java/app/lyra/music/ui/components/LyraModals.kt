package app.lyra.music.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraElevation
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme

/**
 * Solid architectural modal bottom sheet for LYRA.
 * Eliminates translucent backdrop sampling and blurred overlay scrims.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyraModalSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    title: String? = null,
    subtitle: String? = null,
    shape: Shape = LyraShapes.Sheet,
    contentWindowInsets: @Composable () -> WindowInsets = { WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom) },
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        shape = shape,
        containerColor = colors.surfaceLow,
        contentColor = colors.primaryText,
        scrimColor = colors.scrim,
        contentWindowInsets = contentWindowInsets,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = spacing.space3)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(LyraShapes.Pill)
                    .background(colors.outlineStrong.copy(alpha = 0.45f)),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = spacing.space4),
        ) {
            if (!title.isNullOrBlank() || !subtitle.isNullOrBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.pageGutter, vertical = spacing.space2),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (!title.isNullOrBlank()) {
                        Text(
                            text = title,
                            style = typography.headlineSection,
                            color = colors.primaryText,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = typography.bodySecondary,
                            color = colors.secondaryText,
                        )
                    }
                }
                Spacer(Modifier.height(spacing.space2))
                LyraDivider()
            }
            content()
        }
    }
}

/**
 * Architectural Alert Dialog with crisp surface elevation, readable measure,
 * and minimum `48dp` Confirm/Dismiss touch targets.
 */
@Composable
fun LyraDialog(
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    body: String? = null,
    dismissLabel: String? = "Cancel",
    destructive: Boolean = false,
    confirmEnabled: Boolean = true,
    confirmLoading: Boolean = false,
    icon: ImageVector? = null,
    extraContent: @Composable (ColumnScope.() -> Unit)? = null,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        shape = LyraShapes.Dialog,
        containerColor = colors.surfaceLow,
        titleContentColor = colors.primaryText,
        textContentColor = colors.secondaryText,
        icon = icon?.let {
            {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = if (destructive) colors.error else colors.interactiveAccent,
                    modifier = Modifier.size(28.dp),
                )
            }
        },
        title = {
            Text(
                text = title,
                style = typography.headlineSection,
                color = colors.primaryText,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing.space3),
            ) {
                if (!body.isNullOrBlank()) {
                    Text(
                        text = body,
                        style = typography.bodySecondary,
                        color = colors.secondaryText,
                    )
                }
                extraContent?.invoke(this)
            }
        },
        confirmButton = {
            LyraButton(
                text = confirmLabel,
                onClick = onConfirm,
                enabled = confirmEnabled,
                loading = confirmLoading,
                style = if (destructive) LyraButtonStyle.Destructive else LyraButtonStyle.Primary,
            )
        },
        dismissButton = dismissLabel?.let { label ->
            {
                LyraButton(
                    text = label,
                    onClick = onDismissRequest,
                    style = LyraButtonStyle.Ghost,
                )
            }
        },
    )
}

/**
 * Non-modal confirmation / undo bar anchored cleanly above bottom navigation or mini dock.
 */
@Composable
fun LyraSnackbarBar(
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 560.dp)
            .heightIn(min = 52.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = LyraShapes.Card,
        color = colors.surfaceHighest,
        contentColor = colors.primaryText,
        border = BorderStroke(spacing.hairline, colors.outlineStrong.copy(alpha = 0.4f)),
        shadowElevation = LyraElevation.Dock,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = spacing.space4, end = spacing.space1, top = spacing.space1, bottom = spacing.space1),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                style = typography.bodySecondary,
                color = colors.primaryText,
                modifier = Modifier.weight(1f),
            )
            if (!actionLabel.isNullOrBlank() && onAction != null) {
                Spacer(Modifier.width(spacing.space2))
                LyraButton(
                    text = actionLabel,
                    onClick = onAction,
                    style = LyraButtonStyle.Ghost,
                )
            }
            if (onDismiss != null) {
                LyraIconButton(
                    icon = LyraIcons.Close,
                    contentDescription = "Dismiss notification",
                    onClick = onDismiss,
                    contentColor = colors.secondaryText,
                )
            }
        }
    }
}
