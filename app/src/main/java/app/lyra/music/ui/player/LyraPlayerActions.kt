package app.lyra.music.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lyra.music.R
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.lyraPressFeedback
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme

@Composable
internal fun LyraPlayerActionDock(
    isLyricsActive: Boolean,
    isQueueActive: Boolean,
    isCastActive: Boolean,
    isJamActive: Boolean = false,
    onOpenLyrics: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenJam: () -> Unit,
    onOpenCast: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val spacing = LyraTheme.spacing

    LyraCard(
        modifier = modifier.fillMaxWidth(),
        shape = LyraShapes.Card,
        containerColor = colors.surfaceLow,
        borderColor = colors.hairline,
        showHairline = true,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.space1, vertical = spacing.space2),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DockActionItem(
                icon = LyraIcons.Lyrics,
                label = stringResource(R.string.lyra_player_action_lyrics),
                selected = isLyricsActive,
                onClick = onOpenLyrics,
                modifier = Modifier.weight(1f),
            )
            DockActionItem(
                icon = LyraIcons.Queue,
                label = stringResource(R.string.lyra_player_action_queue),
                selected = isQueueActive,
                onClick = onOpenQueue,
                modifier = Modifier.weight(1f),
            )
            DockActionItem(
                icon = LyraIcons.Equalizer,
                label = stringResource(R.string.lyra_player_action_equalizer),
                selected = false,
                onClick = onOpenEqualizer,
                modifier = Modifier.weight(1f),
            )
            DockActionItem(
                icon = if (isJamActive) LyraIcons.JamRoomFilled else LyraIcons.JamRoomOutline,
                label = stringResource(R.string.lyra_player_action_jam),
                selected = isJamActive,
                onClick = onOpenJam,
                modifier = Modifier.weight(1f),
            )
            DockActionItem(
                icon = LyraIcons.Cast,
                label = stringResource(R.string.lyra_player_action_cast),
                selected = isCastActive,
                onClick = onOpenCast,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun DockActionItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val interactionSource = remember { MutableInteractionSource() }
    val tint = if (selected) colors.interactiveAccent else colors.primaryText
    val labelColor = if (selected) colors.interactiveAccent else colors.secondaryText

    Column(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(LyraShapes.Control)
            .lyraPressFeedback(interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = typography.studioLabel.copy(
                letterSpacing = 0.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = labelColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
