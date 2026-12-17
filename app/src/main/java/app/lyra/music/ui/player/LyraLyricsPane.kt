package app.lyra.music.ui.player

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.OpenableColumns
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lyra.music.R
import app.lyra.music.data.model.Lyrics
import app.lyra.music.data.model.Song
import app.lyra.music.data.model.SyncedLine
import app.lyra.music.data.preferences.dataStore
import app.lyra.music.ui.components.LyricEasing
import app.lyra.music.ui.components.LyricsShareRequest
import app.lyra.music.ui.components.LyricsShareSheet
import app.lyra.music.ui.components.PickableLine
import app.lyra.music.ui.components.SweptLine
import app.lyra.music.ui.components.SweptText
import app.lyra.music.ui.components.animateToSnapIndex
import app.lyra.music.ui.components.rememberLyricClock
import app.lyra.music.ui.components.rememberLyricsPicker
import app.lyra.music.ui.components.sanitizeLyricLineText
import app.lyra.music.ui.components.snapToSnapIndex
import app.lyra.music.ui.components.snapping.ExperimentalSnapperApi
import app.lyra.music.ui.components.snapping.rememberLazyListSnapperLayoutInfo
import app.lyra.music.ui.components.snapping.rememberSnapperFlingBehavior
import app.lyra.music.ui.state.PlayerViewModelPlaybackFacade
import app.lyra.music.ui.utils.LocalReducedMotion
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraDialog
import app.lyra.music.ui.components.LyraEmptyState
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.utils.LyricsImportSecurity
import app.lyra.music.utils.LyricsImportValidationResult
import app.lyra.music.utils.LyricsUtils
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val KEY_LYRICS_ALIGNMENT = stringPreferencesKey("lyrics_alignment")
private val KEY_SHOW_TRANSLATIONS = booleanPreferencesKey("show_lyrics_translation")
private val KEY_SHOW_ROMANIZATION = booleanPreferencesKey("show_lyrics_romanization")
private val KEY_KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on_lyrics")

internal fun lyraResolveLineEndTimeMs(line: SyncedLine, nextLineStartMs: Int): Long {
    val baseEnd = nextLineStartMs.toLong()
    val lastWordStart = line.words?.maxOfOrNull { it.time.toLong() } ?: line.time.toLong()
    return maxOf(baseEnd, lastWordStart + 1L)
}

internal fun lyraResolveActiveLyricLineIndex(
    lines: List<SyncedLine>,
    positionMs: Long,
    syncOffsetMs: Int,
): Int {
    if (lines.isEmpty()) return -1
    val adjusted = (positionMs + syncOffsetMs.toLong()).coerceAtLeast(0L)
    var low = 0
    var high = lines.lastIndex
    var candidate = -1
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (lines[mid].time.toLong() <= adjusted) {
            candidate = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    if (candidate >= 0) {
        val nextTime = lines.getOrNull(candidate + 1)?.time ?: Int.MAX_VALUE
        val endMs = lyraResolveLineEndTimeMs(lines[candidate], nextTime)
        if (adjusted < endMs) return candidate
    }
    return -1
}

internal fun lyraResolveLyricSeekMs(lineTimeMs: Long, syncOffsetMs: Int): Long =
    (lineTimeMs - syncOffsetMs.toLong()).coerceAtLeast(0L)

internal fun lyraCleanLyricText(raw: String): String =
    sanitizeLyricLineText(raw)

internal fun lyraHasWordTimings(lines: List<SyncedLine>): Boolean =
    lines.any { !it.words.isNullOrEmpty() }

internal fun lyraResolveScrollAnchorPx(viewportPx: Int, itemSizePx: Int): Int {
    if (viewportPx <= 0) return 0
    return (viewportPx * 0.34f).toInt().coerceAtMost((viewportPx - itemSizePx).coerceAtLeast(0)).coerceAtLeast(0)
}

internal fun shouldResetAutoScrollOnSeek(
    previousPositionMs: Long,
    currentPositionMs: Long,
    showSynced: Boolean,
    thresholdMs: Long = 2_500L,
): Boolean = showSynced && abs(currentPositionMs - previousPositionMs) > thresholdMs

@OptIn(ExperimentalFoundationApi::class, ExperimentalSnapperApi::class)
@Composable
internal fun LyraLyricsPane(
    song: Song,
    playbackFacade: PlayerViewModelPlaybackFacade,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    showBackHeader: Boolean = true,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val stableState by playbackFacade.stableState.collectAsStateWithLifecycle()
    val playbackSpeed by playbackFacade.playbackSpeed.collectAsStateWithLifecycle()
    val lyricsSearchState by playbackFacade.lyricsSearchState.collectAsStateWithLifecycle()
    val syncOffsetMs by playbackFacade.lyricsSyncOffsetMs.collectAsStateWithLifecycle()
    val immersiveEnabled by remember(playbackFacade) {
        playbackFacade.settings.map { it.immersiveLyrics }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    val immersiveTimeoutMs by remember(playbackFacade) {
        playbackFacade.settings.map { it.immersiveLyricsTimeoutMs }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = 4000L)
    val wordByWordEnabled by remember(playbackFacade) {
        playbackFacade.settings.map { it.wordByWordLyrics }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = true)
    val reducedMotion = LocalReducedMotion.current

    val lyrics = stableState.lyrics
    val hasSynced = !lyrics?.synced.isNullOrEmpty()
    val hasPlain = !lyrics?.plain.isNullOrEmpty()

    var preferSynced by rememberSaveable(song.id) { mutableStateOf(true) }
    val showSynced = hasSynced && (preferSynced || !hasPlain)

    val alignment by remember(context) {
        context.dataStore.data.map { it[KEY_LYRICS_ALIGNMENT] ?: "left" }
    }.collectAsStateWithLifecycle(initialValue = "left")

    val showTranslations by remember(context) {
        context.dataStore.data.map { it[KEY_SHOW_TRANSLATIONS] ?: true }
    }.collectAsStateWithLifecycle(initialValue = true)

    val showRomanization by remember(context) {
        context.dataStore.data.map { it[KEY_SHOW_ROMANIZATION] ?: true }
    }.collectAsStateWithLifecycle(initialValue = true)

    val keepScreenOn by remember(context) {
        context.dataStore.data.map { it[KEY_KEEP_SCREEN_ON] ?: false }
    }.collectAsStateWithLifecycle(initialValue = false)

    // Platform guarantee: reset wake-lock preference when screen goes off.
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_SCREEN_OFF) {
                    scope.launch {
                        context.dataStore.edit { it[KEY_KEEP_SCREEN_ON] = false }
                    }
                }
            }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
        onDispose { context.unregisterReceiver(receiver) }
    }

    val activity = context as? Activity
    DisposableEffect(activity, keepScreenOn) {
        val window = activity?.window
        if (keepScreenOn && window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    LaunchedEffect(song.id) {
        playbackFacade.loadLyricsForCurrentSong()
    }

    var showOptionsSheet by remember { mutableStateOf(false) }
    var showSearchDialog by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }
    var activeShareRequest by remember { mutableStateOf<LyricsShareRequest?>(null) }
    var interactionPulse by remember(song.id) { mutableIntStateOf(0) }
    var chromeDimmed by remember(song.id, immersiveEnabled) { mutableStateOf(false) }

    val syncedLines = remember(lyrics) { lyrics?.synced.orEmpty().sortedBy { it.time } }
    val plainLines = remember(lyrics) { lyrics?.plain.orEmpty() }
    val cleanSyncedTexts = remember(syncedLines) { syncedLines.map { lyraCleanLyricText(it.line) } }
    val cleanPlainTexts = remember(plainLines) { plainLines.map(::lyraCleanLyricText) }

    val pickableLines = remember(syncedLines, cleanSyncedTexts, cleanPlainTexts, showSynced, showTranslations, showRomanization) {
        if (showSynced) {
            syncedLines.mapIndexed { idx, line ->
                val nextTime = syncedLines.getOrNull(idx + 1)?.time ?: Int.MAX_VALUE
                val cleanText = cleanSyncedTexts[idx]
                val subText = buildList {
                    if (showRomanization && !line.romanization.isNullOrBlank()) add(line.romanization)
                    if (showTranslations && !line.translation.isNullOrBlank()) add(line.translation)
                }.joinToString("\n").ifBlank { null }
                PickableLine(
                    text = cleanText,
                    subText = subText,
                    timing = SweptLine.of(line, nextTime),
                )
            }
        } else {
            cleanPlainTexts.map { cleanText ->
                PickableLine(text = cleanText, subText = null, timing = null)
            }
        }
    }

    val picker = rememberLyricsPicker(
        song = song,
        lines = pickableLines,
        syncOffsetMs = syncOffsetMs.toLong(),
        onCard = { activeShareRequest = it },
    )

    LaunchedEffect(
        immersiveEnabled,
        immersiveTimeoutMs,
        showSynced,
        picker.picking,
        showOptionsSheet,
        showSearchDialog,
        interactionPulse,
    ) {
        if (!immersiveEnabled || !showSynced || picker.picking || showOptionsSheet || showSearchDialog) {
            chromeDimmed = false
            return@LaunchedEffect
        }
        chromeDimmed = false
        delay(immersiveTimeoutMs.coerceIn(1500L, 30_000L))
        chromeDimmed = true
    }

    val chromeAlpha by animateFloatAsState(
        targetValue = if (chromeDimmed) 0.18f else 1f,
        animationSpec = tween(durationMillis = if (reducedMotion) 0 else 280),
        label = "lyraImmersiveLyricsAlpha",
    )

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                var displayName: String? = null
                var sizeBytes: Long? = null
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0) displayName = cursor.getString(nameIdx)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) sizeBytes = cursor.getLong(sizeIdx)
                    }
                }
                val mime = context.contentResolver.getType(uri)
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    LyricsImportSecurity.validateImportedLyricsFile(displayName, mime, stream, sizeBytes)
                }
            }
            when (result) {
                is LyricsImportValidationResult.Valid -> {
                    playbackFacade.importLyricsFromFile(result.value)
                }
                is LyricsImportValidationResult.Invalid -> {
                    Toast.makeText(context, LyricsImportSecurity.messageFor(result.reason), Toast.LENGTH_SHORT).show()
                }
                null -> Unit
            }
        }
    }

    val exportDoneLabel = stringResource(R.string.common_done)
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        val currentLyrics: Lyrics = lyrics ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val payload = LyricsUtils.toLrcString(currentLyrics, preferSynced = showSynced)
            withContext(Dispatchers.IO) {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(payload.toByteArray(Charsets.UTF_8))
                }
            }
            Toast.makeText(context, exportDoneLabel, Toast.LENGTH_SHORT).show()
        }
    }

    val syncedListState = key(song.id) { rememberLazyListState() }
    val hasWordTimings = remember(syncedLines) { lyraHasWordTimings(syncedLines) }
    val sweptLines = remember(syncedLines) {
        syncedLines.mapIndexed { idx, line ->
            SweptLine.of(line, syncedLines.getOrNull(idx + 1)?.time ?: Int.MAX_VALUE)
        }
    }
    val lyricClock = rememberLyricClock(
        positionFlow = playbackFacade.playbackPositionMs,
        offsetMs = syncOffsetMs,
        overrideMs = null,
        isPlaying = stableState.isPlaying,
        isBuffering = stableState.isBuffering,
        playbackSpeed = playbackSpeed,
        resetKey = song.id,
    )
    val activeSyncedIndex by remember(syncedLines, showSynced, lyricClock) {
        derivedStateOf {
            if (showSynced) {
                lyraResolveActiveLyricLineIndex(syncedLines, lyricClock.value, 0)
            } else {
                -1
            }
        }
    }

    var userAutoScrollPaused by remember(song.id, showSynced) { mutableStateOf(false) }
    var lastTouchEndMs by remember(song.id, showSynced) { mutableStateOf(0L) }
    var initialAligned by remember(song.id, syncedLines, showSynced) { mutableStateOf(false) }
    var previousSyncedIndex by remember(song.id, syncedLines, showSynced) { mutableIntStateOf(-1) }

    LaunchedEffect(syncedListState, showSynced) {
        if (!showSynced) return@LaunchedEffect
        syncedListState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> {
                    interactionPulse++
                    userAutoScrollPaused = true
                }
                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    lastTouchEndMs = System.currentTimeMillis()
                }
            }
        }
    }

    LaunchedEffect(userAutoScrollPaused, lastTouchEndMs, picker.picking) {
        if (!userAutoScrollPaused || picker.picking || lastTouchEndMs == 0L) return@LaunchedEffect
        delay(4_500L)
        if (!syncedListState.isScrollInProgress) {
            userAutoScrollPaused = false
        }
    }

    LaunchedEffect(playbackFacade, showSynced, song.id) {
        if (!showSynced) return@LaunchedEffect
        var lastSeekAnchorMs = playbackFacade.playbackPositionMs.value
        playbackFacade.playbackPositionMs.collect { current ->
            if (shouldResetAutoScrollOnSeek(lastSeekAnchorMs, current, showSynced)) {
                userAutoScrollPaused = false
            }
            lastSeekAnchorMs = current
        }
    }

    val snapperLayoutInfo = rememberLazyListSnapperLayoutInfo(
        lazyListState = syncedListState,
        snapOffsetForItem = { layoutInfo, item ->
            val viewport = layoutInfo.endScrollOffset - layoutInfo.startScrollOffset
            lyraResolveScrollAnchorPx(viewport, item.size)
        },
    )
    val syncedFlingBehavior = rememberSnapperFlingBehavior(layoutInfo = snapperLayoutInfo)
    val smoothScrollEasing = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }

    LaunchedEffect(activeSyncedIndex, syncedLines, showSynced, userAutoScrollPaused, picker.picking, reducedMotion) {
        val target = activeSyncedIndex
        if (!showSynced || userAutoScrollPaused || picker.picking || target !in syncedLines.indices) return@LaunchedEffect
        if (syncedListState.layoutInfo.totalItemsCount == 0) {
            withFrameNanos { }
            if (syncedListState.layoutInfo.totalItemsCount == 0) return@LaunchedEffect
        }
        if (!initialAligned) {
            syncedListState.scrollToItem(target)
            snapToSnapIndex(syncedListState, snapperLayoutInfo, target)
            initialAligned = true
            previousSyncedIndex = target
            return@LaunchedEffect
        }
        val jumpDistance = if (previousSyncedIndex >= 0) abs(target - previousSyncedIndex) else 0
        previousSyncedIndex = target
        if (reducedMotion || jumpDistance > 8) {
            syncedListState.scrollToItem(target)
            snapToSnapIndex(syncedListState, snapperLayoutInfo, target)
        } else {
            animateToSnapIndex(
                listState = syncedListState,
                layoutInfo = snapperLayoutInfo,
                targetIndex = target,
                animationSpec = tween(durationMillis = 480, easing = smoothScrollEasing),
            )
        }
    }

    val textAlign = when (alignment) {
        "center" -> TextAlign.Center
        "right" -> TextAlign.End
        else -> TextAlign.Start
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(if (LyraTheme.isMidnight) Color.Transparent else colors.canvas)
            .then(
                if (immersiveEnabled && showSynced && chromeDimmed) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { interactionPulse++ }
                } else {
                    Modifier
                }
            )
            .then(
                if (showBackHeader) {
                    Modifier
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .navigationBarsPadding()
                } else {
                    Modifier
                }
            ),
    ) {
        if (showBackHeader) {
            LyraPlayerSubHeader(
                title = stringResource(R.string.lyrics_title),
                onBack = {
                    interactionPulse++
                    if (picker.picking) picker.cancel() else onBack()
                },
                modifier = Modifier.alpha(chromeAlpha),
                trailingContent = {
                    if (picker.picking) {
                        LyraButton(
                            text = stringResource(R.string.lyrics_share_button),
                            onClick = picker.share,
                            enabled = picker.picks.isNotEmpty(),
                            size = LyraButtonSize.Compact,
                        )
                    } else {
                        LyraIconButton(
                            icon = LyraIcons.MoreVert,
                            contentDescription = stringResource(R.string.lyrics_options),
                            onClick = {
                                interactionPulse++
                                showOptionsSheet = true
                            },
                            contentColor = colors.primaryText,
                            visualSize = 44.dp,
                        )
                    }
                },
            )
        }

        // Pinned mini track card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(chromeAlpha)
                .padding(horizontal = spacing.pageGutter)
                .padding(bottom = spacing.space3),
        ) {
            LyraPlayerMiniTrackCard(
                title = song.title,
                artist = song.displayArtist,
                artworkModel = song.albumArtUriString,
                onClick = if (immersiveEnabled) { { interactionPulse++ } } else null,
                trailing = if (!showBackHeader) {
                    {
                        if (picker.picking) {
                            LyraButton(
                                text = stringResource(R.string.lyrics_share_button),
                                onClick = picker.share,
                                enabled = picker.picks.isNotEmpty(),
                                size = LyraButtonSize.Compact,
                            )
                        } else {
                            LyraIconButton(
                                icon = LyraIcons.MoreVert,
                                contentDescription = stringResource(R.string.lyrics_options),
                                onClick = { showOptionsSheet = true },
                                contentColor = colors.primaryText,
                                visualSize = 40.dp,
                            )
                        }
                    }
                } else {
                    null
                },
            )
        }

        if (picker.picking) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.pageGutter)
                    .padding(bottom = spacing.space2),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.lyra_lyrics_pick_banner),
                    style = typography.studioLabel,
                    color = colors.interactiveAccent,
                )
                LyraButton(
                    text = stringResource(R.string.common_cancel),
                    onClick = picker.cancel,
                    style = LyraButtonStyle.Ghost,
                    size = LyraButtonSize.Compact,
                )
            }
        }

        if (showSynced && !picker.picking) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(chromeAlpha)
                    .padding(horizontal = spacing.pageGutter)
                    .padding(bottom = spacing.space2),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LyraBadge(
                    text = when {
                        !wordByWordEnabled -> stringResource(R.string.lyra_lyrics_badge_line_synced)
                        hasWordTimings -> stringResource(R.string.lyra_lyrics_badge_word_synced)
                        else -> stringResource(R.string.lyra_lyrics_badge_line_synced_fallback)
                    },
                    tone = when {
                        wordByWordEnabled && hasWordTimings -> LyraBadgeTone.IrisTonal
                        else -> LyraBadgeTone.Neutral
                    },
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            when {
                stableState.isLoadingLyrics && lyrics == null -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(spacing.space3),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            strokeWidth = 2.5.dp,
                            color = colors.interactiveAccent,
                        )
                        Text(
                            text = stringResource(R.string.lyrics_loading),
                            style = typography.bodySecondary,
                            color = colors.secondaryText,
                        )
                    }
                }

                showSynced -> {
                    LazyColumn(
                        state = syncedListState,
                        flingBehavior = syncedFlingBehavior,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = spacing.pageGutter,
                            end = spacing.pageGutter,
                            top = spacing.space3,
                            bottom = spacing.space8 + 24.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(spacing.space3),
                    ) {
                        itemsIndexed(
                            items = syncedLines,
                            key = { idx, line -> "${idx}_${line.time}" },
                            contentType = { _, _ -> "synced_lyric" },
                        ) { index, line ->
                            val cleanText = cleanSyncedTexts.getOrElse(index) { lyraCleanLyricText(line.line) }
                            val isActive = index == activeSyncedIndex
                            val isPast = activeSyncedIndex >= 0 && index < activeSyncedIndex
                            val isPicked = index in picker.picks
                            val isInstrumental = cleanText.isBlank()
                            val swept = sweptLines.getOrNull(index)
                            val useWordSweep = wordByWordEnabled &&
                                isActive &&
                                !isPicked &&
                                !isInstrumental &&
                                swept != null &&
                                swept.hasWords

                            val subLine = buildList {
                                if (showRomanization && !line.romanization.isNullOrBlank()) add(line.romanization)
                                if (showTranslations && !line.translation.isNullOrBlank()) add(line.translation)
                            }.joinToString(" · ")

                            val displayText = if (isInstrumental) {
                                stringResource(R.string.lyrics_instrumental)
                            } else {
                                cleanText
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(IntrinsicSize.Min)
                                    .clip(LyraShapes.Control)
                                    .background(if (isPicked) colors.tonalAccentContainer else Color.Transparent)
                                    .combinedClickable(
                                        onClick = {
                                            if (picker.picking) {
                                                picker.toggle(index)
                                            } else {
                                                userAutoScrollPaused = false
                                                playbackFacade.seekTo(
                                                    lyraResolveLyricSeekMs(line.time.toLong(), syncOffsetMs),
                                                )
                                            }
                                        },
                                        onLongClick = { picker.pick(index) },
                                    )
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                // Fixed-width 3dp accent rail so lines never shift horizontally
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .fillMaxHeight()
                                        .clip(LyraShapes.MicroIndicator)
                                        .background(if (isActive) colors.interactiveAccent else Color.Transparent),
                                )
                                Spacer(modifier = Modifier.width(spacing.space3))
                                val uniformStyle = typography.lyricCompactActive.copy(
                                    fontWeight = FontWeight.SemiBold,
                                )
                                val pivotX = when (alignment) {
                                    "center" -> 0.5f
                                    "right" -> 1f
                                    else -> 0f
                                }
                                val rowScale by animateFloatAsState(
                                    targetValue = if (isActive) 1.0f else 0.92f,
                                    animationSpec = tween(durationMillis = if (reducedMotion) 0 else 280),
                                    label = "lyricRowScale",
                                )
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .graphicsLayer {
                                            scaleX = rowScale
                                            scaleY = rowScale
                                            transformOrigin = TransformOrigin(pivotX, 0.5f)
                                        },
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    if (useWordSweep && swept != null) {
                                        SweptText(
                                            line = swept,
                                            clock = lyricClock,
                                            style = uniformStyle,
                                            ink = colors.interactiveAccent,
                                            unsungInk = colors.primaryText.copy(alpha = 0.42f),
                                            textAlign = textAlign,
                                            lit = false,
                                            glowAlpha = 0f,
                                            feather = !reducedMotion,
                                            room = 6.dp,
                                            enableLift = !reducedMotion,
                                        )
                                    } else {
                                        Text(
                                            text = displayText,
                                            style = uniformStyle,
                                            color = when {
                                                isPicked -> colors.onTonalAccentContainer
                                                isActive -> colors.interactiveAccent
                                                isInstrumental -> colors.tertiaryText
                                                isPast -> colors.secondaryText.copy(alpha = 0.65f)
                                                else -> colors.secondaryText
                                            },
                                            textAlign = textAlign,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 2.dp),
                                        )
                                    }
                                    if (subLine.isNotBlank()) {
                                        Text(
                                            text = subLine,
                                            style = typography.bodySecondary,
                                            color = colors.tertiaryText,
                                            textAlign = textAlign,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (userAutoScrollPaused && activeSyncedIndex in syncedLines.indices) {
                        LyraButton(
                            text = stringResource(R.string.lyra_lyrics_jump_live),
                            onClick = {
                                userAutoScrollPaused = false
                                scope.launch {
                                    if (reducedMotion) {
                                        syncedListState.scrollToItem(activeSyncedIndex)
                                        snapToSnapIndex(syncedListState, snapperLayoutInfo, activeSyncedIndex)
                                    } else {
                                        animateToSnapIndex(
                                            listState = syncedListState,
                                            layoutInfo = snapperLayoutInfo,
                                            targetIndex = activeSyncedIndex,
                                            animationSpec = tween(durationMillis = 360, easing = LyricEasing),
                                        )
                                    }
                                }
                            },
                            size = LyraButtonSize.Compact,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = spacing.space4),
                        )
                    }
                }

                hasPlain -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = spacing.pageGutter + spacing.space3,
                            end = spacing.pageGutter,
                            top = spacing.space3,
                            bottom = spacing.space8 + 24.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(spacing.space3),
                    ) {
                        itemsIndexed(
                            items = cleanPlainTexts,
                            key = { idx, _ -> idx },
                            contentType = { _, _ -> "plain_lyric" },
                        ) { index, cleanText ->
                            val isPicked = index in picker.picks
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(LyraShapes.Control)
                                    .background(if (isPicked) colors.tonalAccentContainer else Color.Transparent)
                                    .combinedClickable(
                                        onClick = { if (picker.picking) picker.toggle(index) },
                                        onLongClick = { picker.pick(index) },
                                    )
                                    .padding(vertical = 4.dp),
                            ) {
                                Text(
                                    text = cleanText,
                                    style = typography.lyricCompactPassive,
                                    color = if (isPicked) colors.onTonalAccentContainer else colors.primaryText,
                                    textAlign = textAlign,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }

                else -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(spacing.pageGutter),
                        contentAlignment = Alignment.Center,
                    ) {
                        LyraCard(
                            shape = LyraShapes.Card,
                            containerColor = colors.surfaceLow,
                            borderColor = colors.hairline,
                            showHairline = true,
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(spacing.space5),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(spacing.space3),
                            ) {
                                LyraEmptyState(
                                    title = stringResource(R.string.lyra_lyrics_unavailable_title),
                                    message = stringResource(R.string.lyra_lyrics_unavailable_body),
                                    icon = LyraIcons.Lyrics,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                                ) {
                                    LyraButton(
                                        text = stringResource(R.string.lyra_lyrics_import_action),
                                        onClick = { importLauncher.launch(LyricsImportSecurity.pickerMimeTypes()) },
                                        style = LyraButtonStyle.Outlined,
                                        modifier = Modifier.weight(1f),
                                    )
                                    LyraButton(
                                        text = stringResource(R.string.lyra_lyrics_search_action),
                                        onClick = {
                                            playbackFacade.fetchLyricsForCurrentSong(true)
                                            showSearchDialog = true
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showOptionsSheet) {
        val hasTrans = remember(syncedLines) { syncedLines.any { !it.translation.isNullOrBlank() } }
        val hasRom = remember(syncedLines) { syncedLines.any { !it.romanization.isNullOrBlank() } }
        LyraLyricsOptionsSheet(
            hasSyncedLyrics = hasSynced,
            hasWordTimings = hasWordTimings,
            showSyncedLyrics = showSynced,
            onToggleSynced = { preferSynced = it },
            wordByWordEnabled = wordByWordEnabled,
            onToggleWordByWord = { enabled ->
                playbackFacade.updateSettings { it.copy(wordByWordLyrics = enabled) }
            },
            syncOffsetMs = syncOffsetMs,
            onAdjustSyncOffset = { newOffset ->
                playbackFacade.setLyricsSyncOffset(song.id, newOffset)
            },
            alignment = alignment,
            onAlignmentChange = { newAlignment ->
                scope.launch {
                    context.dataStore.edit { it[KEY_LYRICS_ALIGNMENT] = newAlignment }
                }
            },
            hasTranslations = hasTrans,
            showTranslations = showTranslations,
            onToggleTranslations = { enabled ->
                scope.launch { context.dataStore.edit { it[KEY_SHOW_TRANSLATIONS] = enabled } }
            },
            hasRomanization = hasRom,
            showRomanization = showRomanization,
            onToggleRomanization = { enabled ->
                scope.launch { context.dataStore.edit { it[KEY_SHOW_ROMANIZATION] = enabled } }
            },
            keepScreenOn = keepScreenOn,
            onToggleKeepScreenOn = { enabled ->
                scope.launch { context.dataStore.edit { it[KEY_KEEP_SCREEN_ON] = enabled } }
            },
            onSearchOnline = {
                playbackFacade.fetchLyricsForCurrentSong(true)
                showSearchDialog = true
            },
            onImportFile = {
                importLauncher.launch(LyricsImportSecurity.pickerMimeTypes())
            },
            onExportLyrics = {
                val ext = if (showSynced) "lrc" else "txt"
                val safeTitle = song.title.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                exportLauncher.launch("$safeTitle.$ext")
            },
            onShareLines = {
                picker.beginPicking()
            },
            onRefreshLyrics = {
                playbackFacade.refreshLyricsForCurrentSong()
            },
            onResetLyrics = {
                showResetDialog = true
            },
            diagnostics = lyrics?.diagnostics,
            onDismiss = { showOptionsSheet = false },
        )
    }

    if (showSearchDialog) {
        LyraFetchLyricsDialog(
            uiState = lyricsSearchState,
            currentSong = song,
            onSearchOnline = { playbackFacade.fetchLyricsForCurrentSong(true) },
            onPickResult = { match ->
                playbackFacade.acceptLyricsSearchResult(match)
                showSearchDialog = false
            },
            onManualSearch = { title, artist ->
                playbackFacade.searchLyricsManually(title, artist)
            },
            onImportFile = { importLauncher.launch(LyricsImportSecurity.pickerMimeTypes()) },
            onDismiss = {
                playbackFacade.resetLyricsSearchState()
                showSearchDialog = false
            },
        )
    }

    if (showResetDialog) {
        LyraDialog(
            title = stringResource(R.string.lyrics_reset_dialog_title),
            body = stringResource(R.string.lyrics_reset_dialog_message),
            confirmLabel = stringResource(R.string.common_reset),
            dismissLabel = stringResource(R.string.common_cancel),
            destructive = true,
            onConfirm = {
                playbackFacade.resetLyricsForCurrentSong()
                showResetDialog = false
            },
            onDismissRequest = { showResetDialog = false },
        )
    }

    activeShareRequest?.let { req ->
        LyricsShareSheet(
            request = req,
            onDismiss = { activeShareRequest = null },
        )
    }
}
