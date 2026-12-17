package app.lyra.music.ui.update

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.IntentSenderRequest
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lyra.music.BuildConfig
import app.lyra.music.R
import app.lyra.music.data.AppIcon
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraDialog
import app.lyra.music.ui.components.LyraDivider
import app.lyra.music.ui.theme.LyraElevation
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import java.util.Locale
import app.lyra.music.update.AppUpdater
import app.lyra.music.update.GitHubRelease
import app.lyra.music.update.NoteBlock
import app.lyra.music.update.NoteSpan
import app.lyra.music.update.ReleaseNotes
import app.lyra.music.update.UpdateState
import app.lyra.music.update.Version
import app.lyra.music.update.canCancelDownload
import app.lyra.music.update.canClosePlayDownload
import app.lyra.music.update.canDismiss
import app.lyra.music.update.required

@Composable
internal fun UpdatePrompt() {
    val context = LocalContext.current
    val updater = remember { AppUpdater.get(context) }
    val state by updater.state.collectAsStateWithLifecycle()
    if (!updater.isConfigured || state == UpdateState.Idle || state == UpdateState.Unconfigured) return

    if (state is UpdateState.PlayChecking || state is UpdateState.PlayAvailable || state is UpdateState.PlayDownloading ||
        state is UpdateState.PlayReady || state is UpdateState.PlayFailed
    ) {
        PlayUpdatePrompt(state, updater)
        return
    }

    val installer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }
    fun launchInstaller(current: UpdateState.Ready) {
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", current.file)
            @Suppress("DEPRECATION")
            val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
                .putExtra(Intent.EXTRA_RETURN_RESULT, true)
            intent.clipData = ClipData.newRawUri("LYRA update", uri)
            installer.launch(intent)
        } catch (_: Exception) {
            updater.installerFailed()
        }
    }

    val installPermission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.packageManager.canRequestPackageInstalls()) {
            (updater.state.value as? UpdateState.Ready)?.let(::launchInstaller)
        }
    }

    fun install(current: UpdateState.Ready) {
        try {
            if (!context.packageManager.canRequestPackageInstalls()) {
                installPermission.launch(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
                )
            } else {
                launchInstaller(current)
            }
        } catch (_: Exception) {
            updater.installerFailed()
        }
    }

    val release = when (val current = state) {
        is UpdateState.Available -> current.release
        is UpdateState.Downloading -> current.release
        is UpdateState.Ready -> current.release
        is UpdateState.Failed -> current.release
        is UpdateState.Notes -> current.release
        else -> null
    }

    fun openRelease() {
        val url = (release?.page ?: GitHubRelease.LATEST_PAGE).takeIf { it.isNotBlank() } ?: return
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: android.content.ActivityNotFoundException) {
        }
    }

    if (release != null) {
        ReleaseCard(
            state = state,
            release = release,
            onDismiss = updater::dismiss,
            onDownload = { if (release.apk != null) updater.download(release) else openRelease() },
            onInstall = ::install,
            onRetry = { updater.download(release) },
            onNotToday = updater::dontRemindToday,
            onReleasePage = ::openRelease,
        )
        return
    }

    val title = when (state) {
        is UpdateState.Checking -> R.string.update_checking
        UpdateState.Current -> R.string.update_current_title
        is UpdateState.Failed -> R.string.update_failed_title
        else -> R.string.update_available
    }
    LyraDialog(
        title = stringResource(title),
        body = when (state) {
            is UpdateState.Failed -> stringResource(R.string.update_check_failed)
            UpdateState.Current -> stringResource(R.string.update_current_description, BuildConfig.VERSION_NAME)
            else -> null
        },
        confirmLabel = stringResource(
            when (state) {
                is UpdateState.Failed -> R.string.update_retry
                UpdateState.Current -> R.string.update_close
                is UpdateState.Checking -> if (state.required) R.string.update_continue else R.string.update_cancel
                else -> R.string.update_close
            },
        ),
        dismissLabel = if (state is UpdateState.Failed && GitHubRelease.LATEST_PAGE.isNotBlank()) {
            stringResource(R.string.update_release_page)
        } else {
            null
        },
        onConfirm = {
            when (state) {
                is UpdateState.Failed -> updater.check(manual = true)
                else -> updater.dismiss()
            }
        },
        onDismissRequest = {
            if (state.canDismiss) {
                if (state is UpdateState.Failed) openRelease()
                updater.dismiss()
            }
        },
        confirmEnabled = state !is UpdateState.Checking || !state.required,
        extraContent = if (state is UpdateState.Checking) {
            { ProgressTrack(fraction = null, modifier = Modifier.padding(top = 4.dp)) }
        } else {
            null
        },
    )
}

@Composable
private fun PlayUpdatePrompt(state: UpdateState, updater: AppUpdater) {
    val available = state as? UpdateState.PlayAvailable
    val downloading = state as? UpdateState.PlayDownloading
    val ready = state is UpdateState.PlayReady
    val checking = state is UpdateState.PlayChecking
    val failed = state is UpdateState.PlayFailed
    val required = state.required
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            updater.check(manual = false)
        } else if (required) {
            updater.check(manual = true)
        } else {
            updater.dismiss()
        }
    }
    val title = when {
        checking -> R.string.update_checking
        failed -> R.string.update_failed_title
        downloading != null -> R.string.update_downloading
        ready -> R.string.update_ready
        else -> R.string.update_available
    }
    val body = when {
        failed -> stringResource(R.string.update_check_failed)
        checking && required -> stringResource(R.string.update_required)
        checking -> null
        downloading != null && downloading.total > 0 -> stringResource(
            R.string.update_progress_of,
            megabytes(downloading.downloaded),
            megabytes(downloading.total),
        )
        downloading != null -> stringResource(R.string.update_play_downloading)
        ready -> stringResource(R.string.update_play_ready)
        required -> stringResource(R.string.update_required)
        available != null -> stringResource(R.string.update_play_available, available.versionCode)
        else -> null
    }
    LyraDialog(
        title = stringResource(title),
        body = body,
        confirmLabel = stringResource(
            when {
                failed || checking -> R.string.update_retry
                downloading != null && !state.canClosePlayDownload -> R.string.update_continue
                downloading != null -> R.string.update_close
                ready -> R.string.update_install
                else -> R.string.update_now
            },
        ),
        dismissLabel = if (available != null && !required) stringResource(R.string.update_later) else null,
        onConfirm = {
            when {
                failed || checking -> updater.check(manual = true)
                downloading != null && !state.canClosePlayDownload -> updater.check(manual = true)
                downloading != null -> updater.dismiss()
                ready -> updater.completePlayUpdate()
                available != null -> {
                    updater.startPlayUpdate(available, launcher)
                }
                else -> updater.check(manual = true)
            }
        },
        onDismissRequest = { if (state.canDismiss) updater.dismiss() },
        extraContent = if (downloading != null) {
            {
                val fraction = if (downloading.total > 0) {
                    (downloading.downloaded.toFloat() / downloading.total).coerceIn(0f, 1f)
                } else 0f
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            }
        } else null,
    )
}

private enum class CardPhase { Offer, Downloading, Ready, Failed, Notes }

@Composable
private fun ReleaseCard(
    state: UpdateState,
    release: GitHubRelease,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onInstall: (UpdateState.Ready) -> Unit,
    onRetry: () -> Unit,
    onNotToday: () -> Unit,
    onReleasePage: () -> Unit,
) {
    val context = LocalContext.current
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val icon by remember(context) { AppIcon.live(context) }.collectAsStateWithLifecycle()
    val appIcon = icon ?: AppIcon.Default
    val phase = when (state) {
        is UpdateState.Downloading -> CardPhase.Downloading
        is UpdateState.Ready -> CardPhase.Ready
        is UpdateState.Failed -> CardPhase.Failed
        is UpdateState.Notes -> CardPhase.Notes
        else -> CardPhase.Offer
    }
    val required = state.required || release.required
    val canDismiss = !required
    val version = Version.parse(release.tag)?.toString() ?: release.tag
    val notes = remember(release.notes) { ReleaseNotes.forApp(ReleaseNotes.parse(release.notes)) }

    Dialog(
        onDismissRequest = { if (canDismiss) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = phase != CardPhase.Downloading && canDismiss,
            dismissOnClickOutside = phase != CardPhase.Downloading && canDismiss,
        ),
    ) {
        LyraCard(
            modifier = Modifier
                .padding(horizontal = spacing.space5)
                .widthIn(max = 380.dp)
                .fillMaxWidth(),
            shape = LyraShapes.Dialog,
            containerColor = colors.surfaceLow,
            borderColor = colors.hairline,
            elevation = LyraElevation.Dock,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = spacing.space6, start = spacing.space5, end = spacing.space5),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(
                    painter = painterResource(appIcon.preview),
                    contentDescription = null,
                    modifier = Modifier
                        .size(64.dp)
                        .clip(LyraShapes.LargeControl)
                        .border(spacing.hairline, colors.outlineStrong, LyraShapes.LargeControl)
                        .background(colors.canvas),
                )
                Spacer(Modifier.height(spacing.space4))
                LyraBadge(
                    text = stringResource(
                        when (phase) {
                            CardPhase.Offer -> R.string.update_eyebrow_new
                            CardPhase.Downloading -> R.string.update_downloading
                            CardPhase.Ready -> R.string.update_ready
                            CardPhase.Failed -> R.string.update_failed_title
                            CardPhase.Notes -> R.string.update_eyebrow_updated
                        },
                    ),
                    tone = if (phase == CardPhase.Failed) LyraBadgeTone.Warning else LyraBadgeTone.IrisTonal,
                )
                Spacer(Modifier.height(spacing.space2))
                Text(
                    text = "LYRA $version",
                    style = typography.headlinePage,
                    color = colors.primaryText,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(spacing.space1))
                val size = release.apk?.bytes?.takeIf { it > 0 }
                Text(
                    text = when {
                        phase == CardPhase.Notes -> stringResource(R.string.update_notes_subtitle)
                        size != null -> stringResource(R.string.update_you_have_size, BuildConfig.VERSION_NAME, megabytes(size))
                        else -> stringResource(R.string.update_you_have, BuildConfig.VERSION_NAME)
                    },
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                    textAlign = TextAlign.Center,
                )
                if (required && phase != CardPhase.Notes) {
                    Caption(stringResource(R.string.update_required), Modifier.padding(top = spacing.space2))
                }
                Spacer(Modifier.height(if (notes.isNotEmpty()) spacing.space4 else spacing.space2))
            }

            if (notes.isNotEmpty()) {
                LyraDivider()
                NotesList(notes, Modifier.weight(1f, fill = false))
                LyraDivider()
            }

            AnimatedContent(
                targetState = phase,
                transitionSpec = { fadeIn(tween(220, delayMillis = 60)) togetherWith fadeOut(tween(120)) using SizeTransform(clip = false) },
                label = "update actions",
            ) { shown ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.space5, vertical = spacing.space4),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    when (shown) {
                        CardPhase.Offer -> {
                            LyraButton(
                                text = stringResource(if (release.apk != null) R.string.update_now else R.string.update_release_page),
                                onClick = onDownload,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (release.apk == null) Caption(stringResource(R.string.update_no_apk))
                            if (canDismiss) SecondaryRow(
                                stringResource(R.string.update_later) to onDismiss,
                                stringResource(R.string.update_not_today) to onNotToday,
                            )
                        }
                        CardPhase.Downloading -> {
                            val current = state as? UpdateState.Downloading
                            val fraction = current?.takeIf { it.total > 0 }?.let { (it.done.toFloat() / it.total).coerceIn(0f, 1f) }
                            ProgressTrack(fraction, Modifier.padding(top = 6.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = spacing.space2),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = if (current != null && current.total > 0) {
                                        stringResource(R.string.update_progress_of, megabytes(current.done), megabytes(current.total))
                                    } else {
                                        stringResource(R.string.update_downloaded, megabytes(current?.done ?: 0))
                                    },
                                    style = typography.bodySecondary,
                                    color = colors.secondaryText,
                                )
                                if (fraction != null) {
                                    Text(
                                        text = "${(fraction * 100).toInt()}%",
                                        style = typography.titleCompact,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.primaryText,
                                    )
                                }
                            }
                            if (state.canCancelDownload) SecondaryRow(stringResource(R.string.update_cancel) to onDismiss)
                        }
                        CardPhase.Ready -> {
                            LyraButton(
                                text = stringResource(R.string.update_install),
                                onClick = { (state as? UpdateState.Ready)?.let(onInstall) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Caption(stringResource(R.string.update_install_description))
                            if (canDismiss) SecondaryRow(stringResource(R.string.update_later) to onDismiss)
                        }
                        CardPhase.Failed -> {
                            val failed = state as? UpdateState.Failed
                            Caption(
                                stringResource(if (failed?.reason == UpdateState.FailureReason.INSUFFICIENT_STORAGE) R.string.update_storage_failed else R.string.update_download_failed),
                                Modifier.padding(bottom = spacing.space3),
                            )
                            LyraButton(text = stringResource(R.string.update_retry), onClick = onRetry, modifier = Modifier.fillMaxWidth())
                            if (canDismiss) SecondaryRow(
                                stringResource(R.string.update_close) to onDismiss,
                                stringResource(R.string.update_release_page) to onReleasePage,
                            ) else SecondaryRow(stringResource(R.string.update_release_page) to onReleasePage)
                        }
                        CardPhase.Notes -> {
                            LyraButton(text = stringResource(R.string.update_continue), onClick = onDismiss, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotesList(blocks: List<NoteBlock>, modifier: Modifier) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val scroll = rememberScrollState()
    val topFade by animateFloatAsState(if (scroll.value > 0) 1f else 0f, label = "notes top fade")
    val bottomFade by animateFloatAsState(if (scroll.canScrollForward) 1f else 0f, label = "notes bottom fade")

    Column(
        modifier
            .fillMaxWidth()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val edge = 28.dp.toPx()
                if (topFade > 0f) drawRect(
                    Brush.verticalGradient(0f to Color.Black.copy(alpha = 1f - topFade), 1f to Color.Black, startY = 0f, endY = edge),
                    size = size.copy(height = edge),
                    blendMode = BlendMode.DstIn,
                )
                if (bottomFade > 0f) drawRect(
                    Brush.verticalGradient(0f to Color.Black, 1f to Color.Black.copy(alpha = 1f - bottomFade), startY = size.height - edge, endY = size.height),
                    topLeft = Offset(0f, size.height - edge),
                    size = size.copy(height = edge),
                    blendMode = BlendMode.DstIn,
                )
            }
            .verticalScroll(scroll)
            .padding(horizontal = spacing.space5, vertical = spacing.space4),
        verticalArrangement = Arrangement.spacedBy(spacing.space3),
    ) {
        blocks.forEachIndexed { index, block ->
            when (block) {
                is NoteBlock.Heading -> Text(
                    text = block.text.uppercase(LocalLocale.current.platformLocale),
                    style = typography.studioLabel,
                    color = colors.secondaryText,
                    modifier = Modifier.padding(top = if (index == 0) 0.dp else spacing.space2),
                )
                is NoteBlock.Bullet -> Row(horizontalArrangement = Arrangement.spacedBy(spacing.space3)) {
                    Box(
                        Modifier
                            .padding(top = 8.dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(colors.interactiveAccent),
                    )
                    Text(
                        text = styled(block.spans),
                        style = typography.bodySecondary,
                        color = colors.secondaryText,
                    )
                }
                is NoteBlock.Paragraph -> Text(
                    text = styled(block.spans),
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                )
                is NoteBlock.Table -> NotesTable(block)
            }
        }
    }
}

@Composable
private fun NotesTable(table: NoteBlock.Table) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val rows = if (table.rows.size > 1) table.rows.drop(1) else table.rows
    Column(
        Modifier
            .fillMaxWidth()
            .clip(LyraShapes.Card)
            .background(colors.surfaceHigh)
            .border(spacing.hairline, colors.hairline, LyraShapes.Card),
    ) {
        rows.forEachIndexed { index, row ->
            if (index > 0) LyraDivider()
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.space3, vertical = spacing.space2),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                row.firstOrNull()?.let {
                    Text(
                        text = styled(it, plain = colors.primaryText),
                        style = typography.bodySecondary,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.primaryText,
                    )
                }
                row.drop(1).forEach {
                    Text(
                        text = styled(it),
                        style = typography.bodySecondary,
                        color = colors.secondaryText,
                    )
                }
            }
        }
    }
}

@Composable
private fun styled(spans: List<NoteSpan>, plain: Color? = null): AnnotatedString {
    val primary = LyraTheme.colors.primaryText
    return buildAnnotatedString {
        spans.forEach { span ->
            val style = when {
                span.code -> SpanStyle(fontFamily = FontFamily.Monospace, color = plain ?: primary)
                span.bold -> SpanStyle(fontWeight = FontWeight.SemiBold, color = primary)
                else -> null
            }
            if (style != null) withStyle(style) { append(span.text) } else append(span.text)
        }
    }
}

@Composable
private fun ProgressTrack(fraction: Float?, modifier: Modifier = Modifier) {
    val colors = LyraTheme.colors
    val shown by animateFloatAsState(fraction ?: 0.3f, spring(stiffness = 120f), label = "update progress")
    Box(
        modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(CircleShape)
            .background(colors.interactiveAccent.copy(alpha = 0.20f)),
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(shown.coerceIn(0.02f, 1f))
                .clip(CircleShape)
                .background(colors.interactiveAccent),
        )
    }
}

@Composable
private fun Caption(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = LyraTheme.typography.bodySecondary,
        color = LyraTheme.colors.secondaryText,
        textAlign = TextAlign.Center,
        modifier = modifier
            .fillMaxWidth()
            .padding(top = LyraTheme.spacing.space2),
    )
}

@Composable
private fun ColumnScope.SecondaryRow(vararg actions: Pair<String, () -> Unit>) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = LyraTheme.spacing.space2),
        horizontalArrangement = Arrangement.spacedBy(LyraTheme.spacing.space2),
    ) {
        actions.forEach { (label, onClick) ->
            LyraButton(
                text = label,
                onClick = onClick,
                modifier = Modifier.weight(1f),
                style = LyraButtonStyle.Ghost,
                size = LyraButtonSize.Compact,
            )
        }
    }
}

private fun megabytes(bytes: Long) = String.format(Locale.getDefault(), "%.1f", bytes / (1024.0 * 1024.0))
