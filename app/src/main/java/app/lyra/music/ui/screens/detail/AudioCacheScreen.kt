package app.lyra.music.ui.screens.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavHostController
import app.lyra.music.R
import app.lyra.music.playback.CachedAudio
import app.lyra.music.ui.components.SmartImage
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.components.SmartImageCompactListTargetSize
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraChip
import app.lyra.music.ui.components.LyraPageScaffold
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import app.lyra.music.ui.screens.settings.SettingsSection
import app.lyra.music.ui.screens.settings.SliderSettingsItem
import app.lyra.music.ui.screens.settings.SwitchSettingItem
import app.lyra.music.ui.screens.settings.formatSize

private enum class CacheSort { RECENT, SIZE, TITLE }

/** What the size slider offers, from a few hours of listening to a very large collection. */
private val SIZE_STEPS_MB = listOf(512, 1024, 2048, 4096, 8192, 16384, 32768)
private const val MAX_PRELOADED_TRACKS = 20

@Composable
internal fun AudioCacheScreen(accountFacade: LyraModelAccountAndSettingsFacade, navController: NavHostController) {
    val scope = rememberCoroutineScope()
    val settings by accountFacade.settings.collectAsStateWithLifecycle()
    var entries by remember { mutableStateOf<List<CachedAudio>>(emptyList()) }
    var used by remember { mutableLongStateOf(0L) }
    var free by remember { mutableLongStateOf(0L) }
    var revision by remember { mutableIntStateOf(0) }
    var sort by remember { mutableStateOf(CacheSort.RECENT) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, revision, settings.audioCacheLimitMb) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                withContext(Dispatchers.IO) {
                    entries = accountFacade.audioCacheEntries()
                    used = accountFacade.audioCacheUsedBytes()
                    free = accountFacade.freeStorageBytes()
                }
                selected = selected.intersect(entries.map { it.track.id }.toSet())
                kotlinx.coroutines.delay(2_000)
            }
        }
    }
    val sorted = remember(entries, sort) {
        when (sort) {
            CacheSort.RECENT -> entries.sortedByDescending(CachedAudio::lastPlayedMs)
            CacheSort.SIZE -> entries.sortedByDescending(CachedAudio::sizeBytes)
            CacheSort.TITLE -> entries.sortedBy { it.track.title.lowercase() }
        }
    }
    val spacing = LyraTheme.spacing
    LyraPageScaffold(
        title = stringResource(R.string.audio_cache_title),
        onBack = { navController.popBackStack() },
    ) { inner ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = 840.dp)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = spacing.pageGutter,
                    end = spacing.pageGutter,
                    top = spacing.space2,
                    bottom = spacing.dockHeight + spacing.space6,
                ),
                verticalArrangement = Arrangement.spacedBy(spacing.space2),
            ) {
                item(key = "cache_usage", contentType = "usage_card") {
                    UsageCard(used, settings.audioCacheLimitMb * MB, free, entries)
                }
                item(key = "cache_controls", contentType = "settings_group") {
                    SettingsSection(title = stringResource(R.string.lyra_storage_preloading_section)) {
                        var position by remember(settings.audioCacheLimitMb) {
                            mutableFloatStateOf(SIZE_STEPS_MB.indexOfFirst { it >= settings.audioCacheLimitMb }.coerceAtLeast(0).toFloat())
                        }
                        SliderSettingsItem(
                            label = stringResource(R.string.audio_cache_limit),
                            value = position,
                            valueRange = 0f..SIZE_STEPS_MB.lastIndex.toFloat(),
                            steps = SIZE_STEPS_MB.size - 2,
                            onValueChange = { position = it },
                            onValueChangeFinished = { accountFacade.setAudioCacheLimitMb(SIZE_STEPS_MB[position.roundToInt()]) },
                            valueText = { formatSize(SIZE_STEPS_MB[it.roundToInt()] * MB) },
                        )
                        SwitchSettingItem(
                            stringResource(R.string.audio_cache_played_title),
                            stringResource(R.string.audio_cache_played_description),
                            settings.cachePlayedTracks,
                            { enabled -> accountFacade.updateSettings { it.copy(cachePlayedTracks = enabled) } },
                            leadingIcon = null,
                        )
                        SwitchSettingItem(
                            stringResource(R.string.audio_cache_preload_enabled_title),
                            stringResource(R.string.audio_cache_preload_enabled_description),
                            settings.preloadUpcomingTracks,
                            { enabled -> accountFacade.updateSettings { it.copy(preloadUpcomingTracks = enabled) } },
                            leadingIcon = null,
                        )
                        SwitchSettingItem(
                            stringResource(R.string.audio_cache_mobile),
                            stringResource(R.string.audio_cache_mobile_description),
                            settings.preloadOnMobile,
                            { enabled -> accountFacade.updateSettings { it.copy(preloadOnMobile = enabled) } },
                            leadingIcon = null,
                            enabled = settings.preloadUpcomingTracks,
                        )
                        var count by remember(settings.preloadTracks) { mutableFloatStateOf(settings.preloadTracks.toFloat()) }
                        SliderSettingsItem(
                            label = stringResource(R.string.audio_cache_preload),
                            value = count,
                            valueRange = 1f..MAX_PRELOADED_TRACKS.toFloat(),
                            steps = MAX_PRELOADED_TRACKS - 2,
                            onValueChange = { count = it },
                            onValueChangeFinished = { accountFacade.updateSettings { s -> s.copy(preloadTracks = count.roundToInt()) } },
                            valueText = { it.roundToInt().toString() },
                            enabled = settings.preloadUpcomingTracks,
                        )
                    }
                }
                item(key = "cache_sort", contentType = "sort_chips") {
                    Row(Modifier.fillMaxWidth().padding(top = spacing.space2), horizontalArrangement = Arrangement.spacedBy(spacing.space2)) {
                        LyraChip(stringResource(R.string.audio_cache_sort_recent), sort == CacheSort.RECENT, { sort = CacheSort.RECENT })
                        LyraChip(stringResource(R.string.audio_cache_sort_size), sort == CacheSort.SIZE, { sort = CacheSort.SIZE })
                        LyraChip(stringResource(R.string.audio_cache_sort_title), sort == CacheSort.TITLE, { sort = CacheSort.TITLE })
                    }
                }
                item(key = "cache_bulk_actions", contentType = "bulk_actions") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing.space2)) {
                        LyraButton(
                            text = stringResource(R.string.audio_cache_remove_selected, selected.size),
                            modifier = Modifier.weight(1f),
                            size = LyraButtonSize.Compact,
                            style = LyraButtonStyle.Destructive,
                            enabled = selected.isNotEmpty(),
                            onClick = {
                                val ids = selected
                                scope.launch {
                                    withContext(Dispatchers.IO) { accountFacade.removeFromAudioCache(ids) }
                                    selected = emptySet()
                                    revision++
                                }
                            },
                        )
                        LyraButton(
                            text = stringResource(R.string.audio_cache_select_all),
                            modifier = Modifier.weight(1f),
                            size = LyraButtonSize.Compact,
                            style = LyraButtonStyle.Tonal,
                            enabled = entries.isNotEmpty(),
                            onClick = {
                                selected = if (selected.size == entries.size) emptySet() else entries.map { it.track.id }.toSet()
                            },
                        )
                    }
                }
                items(
                    items = sorted,
                    key = { it.track.id },
                    contentType = { "cached_audio" },
                ) { entry ->
                    CachedTrackRow(entry, entry.track.id in selected) {
                        selected = if (entry.track.id in selected) selected - entry.track.id else selected + entry.track.id
                    }
                }
            }
        }
    }
}

@Composable
private fun UsageCard(used: Long, limit: Long, free: Long, entries: List<CachedAudio>) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val fraction = (used.toFloat() / limit.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
    LyraCard(
        shape = LyraShapes.Card,
        containerColor = colors.surfaceLow,
        borderColor = colors.hairline,
        showHairline = true,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(spacing.space4), verticalArrangement = Arrangement.spacedBy(spacing.space2)) {
            Text(
                stringResource(R.string.audio_cache_usage, formatSize(used), formatSize(limit)),
                style = typography.titleCompact,
                fontWeight = FontWeight.SemiBold,
                color = colors.primaryText,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(LyraShapes.MicroIndicator)
                    .background(colors.dockTrack),
            ) {
                Box(Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .widthIn(min = if (fraction > 0f) 6.dp else 0.dp)
                            .fillMaxWidth(fraction)
                            .clip(LyraShapes.MicroIndicator)
                            .background(colors.interactiveAccent),
                    )
                }
            }
            Text(
                stringResource(R.string.audio_cache_summary, entries.count { it.isComplete }, entries.count { !it.isComplete }, formatSize(free)),
                style = typography.bodySecondary,
                color = colors.secondaryText,
            )
        }
    }
}

@Composable
private fun CachedTrackRow(entry: CachedAudio, selected: Boolean, onToggle: () -> Unit) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    LyraCard(
        shape = LyraShapes.Card,
        containerColor = if (selected) colors.tonalAccentContainer else colors.surfaceLow,
        borderColor = if (selected) colors.interactiveAccent else colors.hairline,
        showHairline = true,
        onClick = onToggle,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = spacing.rowMinHeight)
                .padding(spacing.space3),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(44.dp).clip(LyraShapes.ArtworkSmall).background(colors.surfaceHigh),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    selected -> Icon(LyraIcons.Check, stringResource(R.string.audio_cache_selected), tint = colors.interactiveAccent)
                    entry.track.imageUrl != null -> SmartImage(
                        model = entry.track.imageUrl,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        shape = LyraShapes.ArtworkSmall,
                        targetSize = SmartImageCompactListTargetSize,
                    )
                    else -> Icon(LyraIcons.MusicNote, null, tint = colors.secondaryText)
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = spacing.space3), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    entry.track.title.ifEmpty { stringResource(R.string.audio_cache_unknown_track) },
                    style = typography.titleCard,
                    color = if (selected) colors.onTonalAccentContainer else colors.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    entry.track.subtitle,
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(entryDetail(entry), style = typography.studioTimecode, color = colors.tertiaryText, maxLines = 1)
            }
        }
    }
}

@Composable
private fun entryDetail(entry: CachedAudio): String {
    val size = formatSize(entry.sizeBytes)
    val state = if (entry.isComplete) stringResource(R.string.audio_cache_complete)
    else stringResource(R.string.audio_cache_partial, (entry.sizeBytes * 100 / entry.expectedBytes.coerceAtLeast(1)).toInt())
    val heard = if (entry.lastPlayedMs > 0) {
        android.text.format.DateUtils.getRelativeTimeSpanString(
            entry.lastPlayedMs, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS,
        ).toString()
    } else stringResource(R.string.audio_cache_preloaded)
    return "$size · $state · $heard"
}

private const val MB = 1024L * 1024
