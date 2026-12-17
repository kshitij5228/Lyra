package app.lyra.music.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lyra.music.R
import app.lyra.music.data.Music
import app.lyra.music.playback.downloadProgressText
import app.lyra.music.ui.state.PlayerViewModelPlaybackFacade
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraTheme

@Composable
fun CollectionDownloadButton(playbackFacade: PlayerViewModelPlaybackFacade, item: Music) {
    val collections by playbackFacade.downloadCollections.collectAsStateWithLifecycle()
    val preparations by playbackFacade.downloadPreparations.collectAsStateWithLifecycle()
    val progress = collections[item.id]
    val complete = progress?.isComplete == true
    val requested = progress != null || item.id in preparations
    val colors = LyraTheme.colors
    FilledTonalIconButton(
        onClick = { playbackFacade.toggleDownloadItem(item) },
        colors = if (complete) {
            IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = colors.interactiveAccent,
                contentColor = colors.onInteractiveAccent,
            )
        } else {
            IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = colors.surfaceHigh,
                contentColor = colors.primaryText,
            )
        },
    ) {
        Icon(
            imageVector = if (complete) LyraIcons.Downloaded else LyraIcons.Download,
            contentDescription = stringResource(
                if (complete) R.string.download_remove
                else if (requested) R.string.download_cancel
                else R.string.download_action,
            ),
        )
    }
}

@Composable
fun CollectionDownloadProgress(playbackFacade: PlayerViewModelPlaybackFacade, item: Music) {
    val collections by playbackFacade.downloadCollections.collectAsStateWithLifecycle()
    val preparations by playbackFacade.downloadPreparations.collectAsStateWithLifecycle()
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    if (item.id in preparations) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = spacing.space2),
            verticalArrangement = Arrangement.spacedBy(spacing.space2),
        ) {
            Text(
                text = stringResource(R.string.download_preparing),
                style = typography.bodySecondary,
                color = colors.secondaryText,
            )
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = colors.interactiveAccent,
                trackColor = colors.surfaceHighest,
            )
        }
        return
    }
    val progress = collections[item.id] ?: return
    if (progress.isComplete) return
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = spacing.space2),
        verticalArrangement = Arrangement.spacedBy(spacing.space2),
    ) {
        Text(
            text = downloadProgressText(context, progress.percent, progress.completed, progress.total, progress.remainingSeconds),
            style = typography.bodySecondary,
            color = colors.secondaryText,
        )
        LinearProgressIndicator(
            progress = { progress.percent / 100f },
            modifier = Modifier.fillMaxWidth(),
            color = colors.interactiveAccent,
            trackColor = colors.surfaceHighest,
        )
        if (progress.paused) {
            Text(
                text = stringResource(R.string.download_waiting_network),
                style = typography.bodySecondary,
                color = colors.secondaryText,
            )
        }
        if (progress.failed) {
            LyraButton(
                text = stringResource(R.string.download_retry_needed),
                onClick = { playbackFacade.downloadItem(item) },
                size = LyraButtonSize.Compact,
                style = LyraButtonStyle.Ghost,
            )
        }
    }
}
