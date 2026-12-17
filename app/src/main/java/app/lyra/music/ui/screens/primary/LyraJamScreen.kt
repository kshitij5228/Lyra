package app.lyra.music.ui.screens.primary

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import app.lyra.music.BuildConfig
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.lyra.music.R
import app.lyra.music.data.jam.DiscoveredLocalJamRoom
import app.lyra.music.data.jam.JamConnectionState
import app.lyra.music.data.jam.JamParticipant
import app.lyra.music.data.jam.JamQueueItem
import app.lyra.music.data.jam.JamRoomSnapshot
import app.lyra.music.data.jam.JamSyncStatus
import app.lyra.music.data.jam.LocalJamQrCodec
import app.lyra.music.data.model.Song
import app.lyra.music.ui.components.subcomps.PlayingEqIcon
import app.lyra.music.ui.state.LyraJamViewModelFacade
import app.lyra.music.ui.state.PlayerViewModelPlaybackFacade
import app.lyra.music.ui.viewmodel.JamUiState
import app.lyra.music.ui.components.LyraArtworkFrame
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraDialog
import app.lyra.music.ui.components.LyraEmptyState
import app.lyra.music.ui.components.LyraIconButton
import app.lyra.music.ui.components.LyraModalSheet
import app.lyra.music.ui.components.LyraSearchField
import app.lyra.music.ui.components.LyraSwitch
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.player.LyraPlayerSubHeader
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.utils.formatDuration
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive

private enum class JamTab {
    QUEUE,
    PARTICIPANTS,
}

internal fun lyraJamNormalizeCode(raw: String): String = raw.trim().uppercase()

internal fun lyraJamInitials(name: String): String {
    val parts = name.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    return when {
        parts.isEmpty() -> "?"
        parts.size == 1 -> parts[0].take(2).uppercase()
        else -> "${parts[0].first()}${parts[1].first()}".uppercase()
    }
}

internal fun lyraJamUpNextItems(
    queue: List<JamQueueItem>,
    currentIndex: Int,
): List<Pair<Int, JamQueueItem>> {
    if (queue.isEmpty()) return emptyList()
    val start = (currentIndex + 1).coerceAtLeast(0)
    if (start >= queue.size) return emptyList()
    return (start until queue.size).map { idx -> idx to queue[idx] }
}

@Composable
internal fun LyraJamScreen(
    navController: NavController,
    jamFacade: LyraJamViewModelFacade,
    playbackFacade: PlayerViewModelPlaybackFacade,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val context = LocalContext.current

    val state by jamFacade.uiState.collectAsStateWithLifecycle()
    val playerUiState by playbackFacade.playerUiState.collectAsStateWithLifecycle()
    val stablePlayerState by playbackFacade.stableState.collectAsStateWithLifecycle()
    val localQueue = playerUiState.currentPlaybackQueue
    val room = state.room
    val isHost = jamFacade.isHost(state)
    val isCoHost = jamFacade.isCoHost(state)
    val canControlRoomPlayback = jamFacade.canControlRoomPlayback(state)
    val currentRoomTrack = room?.currentTrack
    val matchingStableTrack = currentRoomTrack != null && stablePlayerState.currentSong?.let { song ->
        song.id == currentRoomTrack.id ||
            song.id.removePrefix("spotify:track:") == currentRoomTrack.id.removePrefix("spotify:track:") ||
            (song.title.equals(currentRoomTrack.title, ignoreCase = true) &&
                song.displayArtist.equals(currentRoomTrack.artist, ignoreCase = true))
    } == true
    val fallbackTrackDurationMs = if (matchingStableTrack) {
        stablePlayerState.totalDuration.takeIf { it > 0L }
            ?: stablePlayerState.currentSong?.duration?.takeIf { it > 0L }
            ?: 0L
    } else {
        0L
    }

    var selectedTab by rememberSaveable { mutableStateOf(JamTab.QUEUE) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showAddSongsSheet by remember { mutableStateOf(false) }
    var showCloseRoomDialog by remember { mutableStateOf(false) }
    var showClearQueueDialog by remember { mutableStateOf(false) }
    var showDiagnosticsDialog by remember { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }
    var showInviteQrSheet by remember { mutableStateOf(false) }

    DisposableEffect(room == null && state.isLocalMode) {
        if (room == null && state.isLocalMode) {
            jamFacade.startDiscovery()
        }
        onDispose {
            jamFacade.stopDiscovery()
        }
    }

    val jamTitleLabel = stringResource(R.string.jam_title)
    val roomCodeCopiedLabel = stringResource(R.string.jam_room_code_copied)
    val copyRoomCode: (String) -> Unit = { code ->
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(jamTitleLabel, code))
        Toast.makeText(context, "$roomCodeCopiedLabel: $code", Toast.LENGTH_SHORT).show()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(if (LyraTheme.isMidnight) Color.Transparent else colors.canvas)
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        LyraPlayerSubHeader(
            title = stringResource(R.string.jam_title),
            onBack = { navController.navigateUp() },
            trailingContent = {
                if (room != null) {
                    Box {
                        LyraIconButton(
                            icon = LyraIcons.MoreVert,
                            contentDescription = stringResource(R.string.player_cd_more_options),
                            onClick = { showOverflowMenu = true },
                            contentColor = colors.primaryText,
                            visualSize = 44.dp,
                        )
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false },
                            containerColor = colors.surfaceLow,
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.jam_copy_room_code)) },
                                leadingIcon = { Icon(LyraIcons.Link, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    copyRoomCode(room.roomCode)
                                },
                                colors = MenuDefaults.itemColors(textColor = colors.primaryText, leadingIconColor = colors.secondaryText),
                            )
                            if (BuildConfig.DEBUG) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.jam_sync_diagnostics_title)) },
                                    leadingIcon = { Icon(LyraIcons.Info, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        showDiagnosticsDialog = true
                                    },
                                    colors = MenuDefaults.itemColors(textColor = colors.primaryText, leadingIconColor = colors.secondaryText),
                                )
                            }
                            if (!state.isConnected) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.jam_connecting)) },
                                    leadingIcon = { Icon(LyraIcons.Refresh, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        jamFacade.reconnect()
                                    },
                                    colors = MenuDefaults.itemColors(textColor = colors.primaryText, leadingIconColor = colors.secondaryText),
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.jam_leave_room)) },
                                leadingIcon = { Icon(LyraIcons.Back, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    jamFacade.leaveRoom()
                                },
                                colors = MenuDefaults.itemColors(textColor = colors.primaryText, leadingIconColor = colors.secondaryText),
                            )
                            if (isHost) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.jam_close_room)) },
                                    leadingIcon = { Icon(LyraIcons.Close, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        showCloseRoomDialog = true
                                    },
                                    colors = MenuDefaults.itemColors(textColor = colors.error, leadingIconColor = colors.error),
                                )
                            }
                        }
                    }
                }
            },
        )

        if (room == null) {
            JamLobbyContent(
                state = state,
                onDisplayNameChange = jamFacade::setDisplayName,
                onCreateRoom = jamFacade::createRoom,
                onJoinRoom = { code -> jamFacade.joinRoom(lyraJamNormalizeCode(code)) },
                onRefreshDiscovery = jamFacade::refreshDiscovery,
                onJoinDiscovered = { discovered -> jamFacade.joinDiscoveredRoom(discovered.target) },
                onOpenQrScanner = { showQrScanner = true },
                bottomPadding = contentPadding.calculateBottomPadding(),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
        } else {
            JamActiveRoomContent(
                state = state,
                room = room,
                isHost = isHost,
                isCoHost = isCoHost,
                canControlPlayback = canControlRoomPlayback,
                localQueue = localQueue,
                isTrackAvailable = jamFacade::isTrackAvailable,
                estimateRoomPositionMs = { jamFacade.estimatedRoomPositionMs(room) },
                playbackPositionFlow = playbackFacade.playbackPositionMs,
                matchingStableTrack = matchingStableTrack,
                fallbackTrackDurationMs = fallbackTrackDurationMs,
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it },
                onCopyCode = {
                    if (state.localQrPayload != null) {
                        showInviteQrSheet = true
                    } else {
                        copyRoomCode(room.roomCode)
                    }
                },
                onSyncNow = { jamFacade.requestSyncNow(forceHardResync = true) },
                onAdjustAudioOffset = jamFacade::adjustAudioOutputOffsetMs,
                onResetAudioOffset = jamFacade::resetAudioOutputOffsetMs,
                onReconnect = jamFacade::reconnect,
                onPlayPause = jamFacade::toggleRoomPlayback,
                onToggleLocalPause = jamFacade::toggleLocalPause,
                onPrevious = jamFacade::previousRoomTrack,
                onNext = jamFacade::nextRoomTrack,
                onSeek = jamFacade::seekRoom,
                onSelectTrack = jamFacade::selectRoomTrack,
                onVoteSkip = jamFacade::voteToSkip,
                onSetLocalOpenRoom = jamFacade::setLocalOpenRoom,
                onAddSongs = { showAddSongsSheet = true },
                onReorder = jamFacade::reorder,
                onRemoveItem = jamFacade::removeQueueItem,
                onClearQueue = { showClearQueueDialog = true },
                onTransferHost = jamFacade::transferHost,
                onSetCoHost = jamFacade::setCoHost,
                onKickParticipant = jamFacade::kickParticipant,
                onUpdatePermissions = jamFacade::updatePermissions,
                bottomPadding = contentPadding.calculateBottomPadding(),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
        }
    }

    if (showAddSongsSheet) {
        val seedSongs = remember(localQueue, state.preJamSongs) {
            (localQueue + state.preJamSongs)
                .sortedByDescending { it.duration > 0L }
                .distinctBy(Song::id)
        }
        LyraJamAddSongsSheet(
            songs = seedSongs,
            onSearch = jamFacade::searchTracksForPicker,
            onDismiss = { showAddSongsSheet = false },
            onAdd = { picked ->
                jamFacade.addSongs(picked)
                showAddSongsSheet = false
            },
        )
    }

    if (showClearQueueDialog) {
        LyraDialog(
            title = stringResource(R.string.jam_clear_queue),
            body = stringResource(R.string.jam_clear_queue_confirm),
            confirmLabel = stringResource(R.string.jam_clear_queue),
            dismissLabel = stringResource(R.string.common_cancel),
            destructive = true,
            onConfirm = {
                jamFacade.clearQueue()
                showClearQueueDialog = false
            },
            onDismissRequest = { showClearQueueDialog = false },
        )
    }

    if (showCloseRoomDialog) {
        LyraDialog(
            title = stringResource(R.string.jam_close_room),
            body = stringResource(R.string.jam_close_confirmation),
            confirmLabel = stringResource(R.string.jam_close_room),
            dismissLabel = stringResource(R.string.common_cancel),
            destructive = true,
            onConfirm = {
                jamFacade.closeRoom()
                showCloseRoomDialog = false
            },
            onDismissRequest = { showCloseRoomDialog = false },
        )
    }

    if (showDiagnosticsDialog && BuildConfig.DEBUG) {
        val report = jamFacade.buildDiagnosticsReport()
        val copiedLabel = stringResource(R.string.jam_diagnostics_copied)
        LyraDialog(
            title = stringResource(R.string.jam_sync_diagnostics_title),
            body = report,
            confirmLabel = stringResource(R.string.jam_diagnostics_copy),
            dismissLabel = stringResource(R.string.common_close),
            onConfirm = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(jamTitleLabel, report))
                Toast.makeText(context, copiedLabel, Toast.LENGTH_SHORT).show()
                showDiagnosticsDialog = false
            },
            onDismissRequest = { showDiagnosticsDialog = false },
        )
    }

    if (showQrScanner) {
        LyraJamQrScannerSheet(
            onQrDecoded = { decodedUri ->
                showQrScanner = false
                jamFacade.joinFromQrUri(decodedUri)
            },
            onDismiss = { showQrScanner = false },
        )
    }

    val inviteQrPayload = state.localQrPayload
    if (showInviteQrSheet && room != null && inviteQrPayload != null) {
        LocalJamInviteQrSheet(
            roomCode = room.roomCode,
            qrPayload = inviteQrPayload,
            hostEndpoint = state.localHostEndpoint,
            onCopyCode = { copyRoomCode(room.roomCode) },
            onDismiss = { showInviteQrSheet = false },
        )
    }

    state.closedNotice?.takeIf { it.isNotBlank() }?.let { closedMsg ->
        LyraDialog(
            title = stringResource(R.string.jam_session_ended_title),
            body = closedMsg,
            confirmLabel = stringResource(R.string.common_ok),
            onConfirm = jamFacade::dismissClosedNotice,
            onDismissRequest = jamFacade::dismissClosedNotice,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LocalJamInviteQrSheet(
    roomCode: String,
    qrPayload: String,
    hostEndpoint: String?,
    onCopyCode: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    var showTroubleshootingDetails by remember { mutableStateOf(false) }
    val qrBitmap = remember(qrPayload) {
        LocalJamQrCodec.renderQrBitmap(qrPayload, sizePx = 512).asImageBitmap()
    }

    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.jam_qr_invite_title),
        subtitle = stringResource(R.string.jam_qr_invite_subtitle, roomCode),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.pageGutter, vertical = spacing.space2),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            Box(
                modifier = Modifier
                    .clip(LyraShapes.Card)
                    .background(Color.White)
                    .padding(14.dp),
            ) {
                Image(
                    bitmap = qrBitmap,
                    contentDescription = roomCode,
                    modifier = Modifier.size(210.dp),
                )
            }

            LyraBadge(
                text = roomCode,
                tone = LyraBadgeTone.IrisTonal,
            )

            LyraButton(
                text = stringResource(R.string.jam_copy_room_code),
                onClick = onCopyCode,
                style = LyraButtonStyle.Tonal,
                leadingIcon = Icons.Outlined.ContentCopy,
                modifier = Modifier.fillMaxWidth(),
            )

            Text(
                text = stringResource(R.string.jam_hotspot_tip),
                style = typography.bodySecondary,
                color = colors.secondaryText,
                textAlign = TextAlign.Center,
            )

            if (!hostEndpoint.isNullOrBlank()) {
                LyraButton(
                    text = stringResource(
                        if (showTroubleshootingDetails) R.string.jam_troubleshooting_hide
                        else R.string.jam_troubleshooting_show,
                    ),
                    onClick = { showTroubleshootingDetails = !showTroubleshootingDetails },
                    style = LyraButtonStyle.Outlined,
                    size = LyraButtonSize.Compact,
                )
                if (showTroubleshootingDetails) {
                    val parts = hostEndpoint.split(":", limit = 2)
                    val hostText = parts.getOrElse(0) { hostEndpoint }
                    val portNum = parts.getOrNull(1)?.toIntOrNull() ?: 0
                    Text(
                        text = stringResource(R.string.jam_troubleshooting_address, hostText, portNum),
                        style = typography.studioLabel,
                        color = colors.secondaryText,
                    )
                }
            }
            Spacer(modifier = Modifier.height(spacing.space3))
        }
    }
}

@Composable
private fun JamLobbyContent(
    state: JamUiState,
    onDisplayNameChange: (String) -> Unit,
    onCreateRoom: (Boolean) -> Unit,
    onJoinRoom: (String) -> Unit,
    onRefreshDiscovery: () -> Unit,
    onJoinDiscovered: (DiscoveredLocalJamRoom) -> Unit,
    onOpenQrScanner: () -> Unit,
    bottomPadding: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    var joinCode by rememberSaveable { mutableStateOf("") }
    var openLocalRoom by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(
            start = spacing.pageGutter,
            end = spacing.pageGutter,
            top = spacing.space2,
            bottom = bottomPadding + spacing.space6,
        ),
        verticalArrangement = Arrangement.spacedBy(spacing.space3),
    ) {
        if (!state.isConfigured && !state.isLocalMode) {
            item {
                JamBannerCard(
                    icon = LyraIcons.CloudOff,
                    text = stringResource(R.string.jam_not_configured),
                    isError = false,
                )
            }
        }
        state.error?.takeIf { it.isNotBlank() }?.let { err ->
            item {
                JamBannerCard(
                    icon = LyraIcons.Error,
                    text = err,
                    isError = true,
                )
            }
        }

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
                        .padding(spacing.space4),
                    verticalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    Text(
                        text = stringResource(R.string.jam_display_name),
                        style = typography.studioLabel,
                        color = colors.secondaryText,
                    )
                    OutlinedTextField(
                        value = state.displayName,
                        onValueChange = onDisplayNameChange,
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.jam_name_required)) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = LyraShapes.Control,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.interactiveAccent,
                            unfocusedBorderColor = colors.hairline,
                            focusedTextColor = colors.primaryText,
                            unfocusedTextColor = colors.primaryText,
                        ),
                    )
                }
            }
        }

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
                        .padding(spacing.space4),
                    verticalArrangement = Arrangement.spacedBy(spacing.space3),
                ) {
                    Text(
                        text = stringResource(
                            if (state.isLocalMode) R.string.jam_local_create_room else R.string.jam_create_room,
                        ),
                        style = typography.titleCard,
                        color = colors.primaryText,
                    )
                    Text(
                        text = stringResource(
                            if (state.isLocalMode) R.string.jam_local_subtitle else R.string.jam_audio_notice,
                        ),
                        style = typography.bodySecondary,
                        color = colors.secondaryText,
                    )
                    if (state.isLocalMode) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = openLocalRoom,
                                onCheckedChange = { openLocalRoom = it },
                                colors = CheckboxDefaults.colors(checkedColor = colors.interactiveAccent),
                            )
                            Column {
                                Text(stringResource(R.string.jam_local_open_room), style = typography.bodySecondary, color = colors.primaryText)
                                Text(stringResource(R.string.jam_local_open_room_hint), style = typography.studioLabel, color = colors.secondaryText)
                            }
                        }
                    }
                    LyraButton(
                        text = stringResource(
                            if (state.isLocalMode) R.string.jam_local_create_room else R.string.jam_create_room,
                        ),
                        onClick = { onCreateRoom(openLocalRoom) },
                        enabled = state.isConfigured && !state.isLoading,
                        loading = state.isLoading,
                        leadingIcon = LyraIcons.JamRoomFilled,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (state.isLocalMode) {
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
                            .padding(spacing.space4),
                        verticalArrangement = Arrangement.spacedBy(spacing.space3),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.jam_nearby_rooms),
                                    style = typography.titleCard,
                                    color = colors.primaryText,
                                )
                                if (state.isDiscoveryScanning) {
                                    Text(
                                        text = stringResource(R.string.jam_nearby_scanning),
                                        style = typography.studioLabel,
                                        color = colors.secondaryText,
                                    )
                                }
                            }
                            LyraIconButton(
                                icon = Icons.Outlined.Refresh,
                                contentDescription = stringResource(R.string.jam_nearby_refresh),
                                onClick = onRefreshDiscovery,
                                contentColor = colors.interactiveAccent,
                            )
                        }

                        if (state.discoveredRooms.isEmpty()) {
                            Text(
                                text = stringResource(R.string.jam_nearby_empty),
                                style = typography.bodySecondary,
                                color = colors.secondaryText,
                            )
                            Text(
                                text = stringResource(R.string.jam_hotspot_tip),
                                style = typography.studioLabel,
                                color = colors.tertiaryText,
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(spacing.space2)) {
                                state.discoveredRooms.forEach { discovered ->
                                    Surface(
                                        shape = LyraShapes.Control,
                                        color = colors.surface,
                                        border = BorderStroke(spacing.hairline, colors.hairline),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = spacing.space3, vertical = spacing.space2),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = discovered.target.roomCode,
                                                    style = typography.titleCompact.copy(fontWeight = FontWeight.SemiBold),
                                                    color = colors.primaryText,
                                                )
                                                Text(
                                                    text = stringResource(
                                                        R.string.jam_nearby_room_meta,
                                                        discovered.target.hostName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.jam_host),
                                                        discovered.memberCount.coerceAtLeast(1),
                                                    ),
                                                    style = typography.bodySecondary,
                                                    color = colors.secondaryText,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            LyraButton(
                                                text = stringResource(R.string.jam_join_room),
                                                onClick = { onJoinDiscovered(discovered) },
                                                enabled = !state.isLoading && state.displayName.isNotBlank(),
                                                size = LyraButtonSize.Compact,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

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
                        .padding(spacing.space4),
                    verticalArrangement = Arrangement.spacedBy(spacing.space3),
                ) {
                    Text(
                        text = stringResource(
                            if (state.isLocalMode) R.string.jam_local_join_room else R.string.jam_join_room,
                        ),
                        style = typography.titleCard,
                        color = colors.primaryText,
                    )
                    if (state.isLocalMode) {
                        LyraButton(
                            text = stringResource(R.string.jam_scan_qr),
                            onClick = onOpenQrScanner,
                            style = LyraButtonStyle.Tonal,
                            leadingIcon = Icons.Outlined.QrCodeScanner,
                            enabled = !state.isLoading && state.displayName.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    OutlinedTextField(
                        value = joinCode,
                        onValueChange = { joinCode = lyraJamNormalizeCode(it).take(8) },
                        singleLine = true,
                        label = { Text(stringResource(R.string.jam_room_code)) },
                        placeholder = { Text(stringResource(R.string.jam_code_required)) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = LyraShapes.Control,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.interactiveAccent,
                            unfocusedBorderColor = colors.hairline,
                            focusedTextColor = colors.primaryText,
                            unfocusedTextColor = colors.primaryText,
                        ),
                    )
                    LyraButton(
                        text = stringResource(R.string.jam_join_room),
                        onClick = { onJoinRoom(joinCode) },
                        style = LyraButtonStyle.Outlined,
                        enabled = state.isConfigured && !state.isLoading && joinCode.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun JamActiveRoomContent(
    state: JamUiState,
    room: JamRoomSnapshot,
    isHost: Boolean,
    isCoHost: Boolean,
    canControlPlayback: Boolean,
    localQueue: List<Song>,
    isTrackAvailable: (app.lyra.music.data.jam.JamTrack, List<Song>) -> Boolean,
    estimateRoomPositionMs: () -> Long,
    playbackPositionFlow: StateFlow<Long>,
    matchingStableTrack: Boolean,
    fallbackTrackDurationMs: Long,
    selectedTab: JamTab,
    onSelectTab: (JamTab) -> Unit,
    onCopyCode: () -> Unit,
    onSyncNow: () -> Unit,
    onAdjustAudioOffset: (Long) -> Unit,
    onResetAudioOffset: () -> Unit,
    onReconnect: () -> Unit,
    onPlayPause: () -> Unit,
    onToggleLocalPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onSelectTrack: (Int) -> Unit,
    onVoteSkip: () -> Unit,
    onSetLocalOpenRoom: (Boolean) -> Unit,
    onAddSongs: () -> Unit,
    onReorder: (Int, Int) -> Unit,
    onRemoveItem: (JamQueueItem) -> Unit,
    onClearQueue: () -> Unit,
    onTransferHost: (String) -> Unit,
    onSetCoHost: (String, Boolean) -> Unit,
    onKickParticipant: (String) -> Unit,
    onUpdatePermissions: (Boolean, Boolean) -> Unit,
    bottomPadding: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    val upNext = remember(room.queue, room.currentIndex) {
        lyraJamUpNextItems(room.queue, room.currentIndex)
    }

    val latestEstimateRoomPosition by rememberUpdatedState(estimateRoomPositionMs)
    var livePosMs by remember(room.roomCode, room.currentTrack?.id) {
        mutableLongStateOf(latestEstimateRoomPosition())
    }
    LaunchedEffect(
        room.roomCode,
        room.playback.isPlaying,
        room.playback.basePositionMs,
        room.playback.anchorServerTimeMs,
        room.playback.scheduledStartAtMs,
        room.currentTrack?.id,
    ) {
        livePosMs = latestEstimateRoomPosition()
        if (room.playback.isPlaying) {
            while (isActive) {
                delay(200L)
                livePosMs = latestEstimateRoomPosition()
            }
        }
    }

    val canAddSongs = canControlPlayback || room.permissions.allowParticipantQueue
    val canVoteSkip = canControlPlayback

    Column(
        modifier = modifier.fillMaxSize(),
    ) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(
                start = spacing.pageGutter,
                end = spacing.pageGutter,
                top = spacing.space1,
                bottom = spacing.space3,
            ),
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            if (state.connectionState == JamConnectionState.RECONNECTING) {
                item {
                    JamBannerCard(
                        icon = LyraIcons.Refresh,
                        text = stringResource(R.string.jam_reconnecting, state.reconnectAttempt.coerceAtLeast(1)),
                        isError = false,
                    )
                }
            }
            state.error?.takeIf { it.isNotBlank() }?.let { err ->
                item {
                    JamBannerCard(icon = LyraIcons.Error, text = err, isError = true)
                }
            }

            // Room Summary Card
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
                        verticalArrangement = Arrangement.spacedBy(spacing.space3),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                        ) {
                            Surface(
                                shape = LyraShapes.ArtworkCard,
                                color = colors.surface,
                                border = BorderStroke(spacing.hairline, colors.hairline),
                                modifier = Modifier.size(48.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = LyraIcons.JamRoomFilled,
                                        contentDescription = null,
                                        tint = colors.interactiveAccent,
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                                ) {
                                    Text(
                                        text = stringResource(R.string.lyra_jam_room_heading, room.roomCode),
                                        style = typography.titleCard,
                                        color = colors.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (isHost) {
                                        LyraBadge(
                                            text = stringResource(R.string.jam_host),
                                            tone = LyraBadgeTone.IrisTonal,
                                        )
                                    } else if (isCoHost) {
                                        LyraBadge(
                                            text = stringResource(R.string.jam_cohost),
                                            tone = LyraBadgeTone.IrisTonal,
                                        )
                                    }
                                }
                                val onlineParticipants = room.participants.count { it.connected }
                                val subtitleText = if (onlineParticipants == room.participants.size) {
                                    stringResource(
                                        R.string.lyra_jam_members_songs,
                                        room.participants.size,
                                        room.queue.size,
                                    )
                                } else {
                                    stringResource(
                                        R.string.jam_members_online_songs,
                                        onlineParticipants,
                                        room.queue.size,
                                    )
                                }
                                Text(
                                    text = subtitleText,
                                    style = typography.bodySecondary,
                                    color = colors.secondaryText,
                                )
                            }
                        }

                        // Avatar row + explicit Invite / Copy Code pill
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy((-6).dp),
                        ) {
                            room.participants.take(6).forEachIndexed { idx, participant ->
                                val bg = if (idx % 2 == 0) colors.tonalAccentContainer else colors.surfaceHigh
                                val fg = if (idx % 2 == 0) colors.onTonalAccentContainer else colors.primaryText
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(bg)
                                        .border(1.5.dp, colors.surfaceLow, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = lyraJamInitials(participant.displayName),
                                        style = typography.studioLabel.copy(fontWeight = FontWeight.SemiBold),
                                        color = fg,
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Surface(
                                onClick = onCopyCode,
                                shape = LyraShapes.Pill,
                                color = colors.surface,
                                border = BorderStroke(spacing.hairline, colors.hairline),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = if (state.localQrPayload != null) Icons.Outlined.QrCode2 else LyraIcons.Link,
                                        contentDescription = stringResource(R.string.lyra_jam_invite_cd),
                                        tint = colors.primaryText,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.jam_invite),
                                        style = typography.studioLabel,
                                        color = colors.primaryText,
                                    )
                                }
                            }
                        }
                        if (isHost && state.isLocalMode) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = spacing.space1),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.jam_local_open_room),
                                    style = typography.studioLabel,
                                    color = colors.secondaryText,
                                    modifier = Modifier.weight(1f),
                                )
                                Checkbox(
                                    checked = state.isLocalOpenRoom,
                                    onCheckedChange = onSetLocalOpenRoom,
                                    modifier = Modifier.size(28.dp),
                                    colors = CheckboxDefaults.colors(checkedColor = colors.interactiveAccent),
                                )
                            }
                        }
                    }
                }
            }

            // Segmented Tab Bar (Queue | Participants)
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(LyraShapes.Control)
                        .background(colors.surface)
                        .border(spacing.hairline, colors.hairline, LyraShapes.Control)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    JamTabPill(
                        label = stringResource(R.string.lyra_jam_tab_queue),
                        selected = selectedTab == JamTab.QUEUE,
                        onClick = { onSelectTab(JamTab.QUEUE) },
                        modifier = Modifier.weight(1f),
                    )
                    JamTabPill(
                        label = stringResource(R.string.lyra_jam_tab_participants),
                        selected = selectedTab == JamTab.PARTICIPANTS,
                        onClick = { onSelectTab(JamTab.PARTICIPANTS) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (selectedTab == JamTab.QUEUE) {
                // Now Playing section
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(spacing.space1)) {
                        Text(
                            text = stringResource(R.string.jam_now_playing),
                            style = typography.studioLabel.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.secondaryText,
                        )
                        LyraCard(
                            shape = LyraShapes.Card,
                            containerColor = colors.surfaceLow,
                            borderColor = colors.hairline,
                            showHairline = true,
                        ) {
                            val currentTrack = room.currentTrack
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(spacing.space3),
                                verticalArrangement = Arrangement.spacedBy(spacing.space2),
                            ) {
                                if (currentTrack == null) {
                                    Text(
                                        text = stringResource(R.string.lyra_jam_waiting_track),
                                        style = typography.bodySecondary,
                                        color = colors.secondaryText,
                                    )
                                } else {
                                    val available = isTrackAvailable(currentTrack, localQueue)
                                    val syncLabel = when (state.syncStatus) {
                                        JamSyncStatus.IDLE -> null
                                        JamSyncStatus.SCHEDULED_WAIT -> stringResource(R.string.jam_status_scheduled_start)
                                        JamSyncStatus.SYNCED -> stringResource(R.string.jam_status_synced)
                                        JamSyncStatus.PAUSED_LOCAL -> stringResource(R.string.jam_status_paused_local)
                                        JamSyncStatus.ADJUSTING_SPEED -> stringResource(R.string.jam_status_adjusting)
                                        JamSyncStatus.SEEKING -> stringResource(R.string.jam_status_seeking)
                                        JamSyncStatus.BUFFERING -> stringResource(R.string.jam_status_buffering)
                                        JamSyncStatus.UNAVAILABLE -> stringResource(R.string.jam_status_unavailable)
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                                    ) {
                                        LyraArtworkFrame(
                                            imageModel = currentTrack.artworkUrl,
                                            contentDescription = currentTrack.title,
                                            size = 48.dp,
                                            shape = LyraShapes.ArtworkSmall,
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = currentTrack.title,
                                                style = typography.titleCompact.copy(fontWeight = FontWeight.SemiBold),
                                                color = colors.primaryText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = if (available) {
                                                    currentTrack.artist
                                                } else {
                                                    stringResource(R.string.jam_no_local_match)
                                                },
                                                style = typography.bodySecondary,
                                                color = if (available) colors.secondaryText else colors.error,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (syncLabel != null) {
                                            LyraBadge(
                                                text = syncLabel,
                                                tone = when (state.syncStatus) {
                                                    JamSyncStatus.SYNCED -> LyraBadgeTone.IrisTonal
                                                    JamSyncStatus.UNAVAILABLE -> LyraBadgeTone.Error
                                                    else -> LyraBadgeTone.Neutral
                                                },
                                            )
                                        }
                                        PlayingEqIcon(
                                            modifier = Modifier.size(width = 22.dp, height = 16.dp),
                                            color = colors.interactiveAccent,
                                            isPlaying = room.playback.isPlaying && !state.isLocallyPaused,
                                        )
                                    }



                                    // Seekbar & timecodes (interactive for host, synchronized monitor for guests)
                                    val localPlaybackPosMs by playbackPositionFlow.collectAsStateWithLifecycle()
                                    val resolvedDurationMs = currentTrack.durationMs.takeIf { it > 0L }
                                        ?: fallbackTrackDurationMs
                                    val effectivePosMs = when {
                                        !matchingStableTrack -> livePosMs
                                        state.syncStatus == JamSyncStatus.BUFFERING ||
                                            state.syncStatus == JamSyncStatus.PAUSED_LOCAL ||
                                            state.syncStatus == JamSyncStatus.UNAVAILABLE -> livePosMs
                                        localPlaybackPosMs == 0L && livePosMs > 1_500L -> livePosMs
                                        else -> localPlaybackPosMs
                                    }.coerceAtLeast(0L)
                                    val sliderRangeMs = resolvedDurationMs.coerceAtLeast(1L)
                                    var draggingProgress by remember { mutableStateOf(false) }
                                    var sliderFraction by remember { mutableFloatStateOf(0f) }
                                    val displayPosMs = if (draggingProgress && resolvedDurationMs > 0L) {
                                        (sliderFraction * resolvedDurationMs).toLong()
                                    } else if (resolvedDurationMs > 0L) {
                                        effectivePosMs.coerceIn(0L, resolvedDurationMs)
                                    } else {
                                        effectivePosMs
                                    }
                                    val progressFraction = (displayPosMs.toFloat() / sliderRangeMs.toFloat()).coerceIn(0f, 1f)

                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        if (canControlPlayback && resolvedDurationMs > 0L) {
                                            Slider(
                                                value = if (draggingProgress) sliderFraction else progressFraction,
                                                onValueChange = { value ->
                                                    draggingProgress = true
                                                    sliderFraction = value
                                                },
                                                onValueChangeFinished = {
                                                    val seekMs = (sliderFraction * resolvedDurationMs).toLong()
                                                    draggingProgress = false
                                                    onSeek(seekMs)
                                                },
                                                colors = SliderDefaults.colors(
                                                    thumbColor = colors.interactiveAccent,
                                                    activeTrackColor = colors.interactiveAccent,
                                                    inactiveTrackColor = colors.surfaceHigh,
                                                ),
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        } else if (resolvedDurationMs > 0L) {
                                            LinearProgressIndicator(
                                                progress = { progressFraction },
                                                color = colors.interactiveAccent,
                                                trackColor = colors.surfaceHigh,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = spacing.space2),
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                text = formatDuration(displayPosMs),
                                                style = typography.studioTimecode,
                                                color = colors.secondaryText,
                                            )
                                            Text(
                                                text = if (resolvedDurationMs > 0L) formatDuration(resolvedDurationMs) else "--:--",
                                                style = typography.studioTimecode,
                                                color = colors.secondaryText,
                                            )
                                        }
                                    }

                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(spacing.space2),
                                    ) {
                                        if (canControlPlayback) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(spacing.space1),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                LyraIconButton(
                                                    icon = LyraIcons.SkipPrevious,
                                                    contentDescription = stringResource(R.string.jam_previous),
                                                    onClick = onPrevious,
                                                    contentColor = colors.primaryText,
                                                )
                                                LyraButton(
                                                    text = if (state.isLocallyPaused) "Resume" else "Local",
                                                    onClick = onToggleLocalPause,
                                                    modifier = Modifier.weight(1f),
                                                    enabled = room.playback.isPlaying || state.isLocallyPaused,
                                                    style = if (state.isLocallyPaused) LyraButtonStyle.Primary else LyraButtonStyle.Outlined,
                                                    size = LyraButtonSize.Compact,
                                                    leadingIcon = if (state.isLocallyPaused) LyraIcons.Play else LyraIcons.Pause,
                                                )
                                                LyraButton(
                                                    text = "Jam",
                                                    onClick = onPlayPause,
                                                    modifier = Modifier.weight(1f),
                                                    style = LyraButtonStyle.Tonal,
                                                    size = LyraButtonSize.Compact,
                                                    leadingIcon = if (room.playback.isPlaying) LyraIcons.Pause else LyraIcons.Play,
                                                )
                                                LyraIconButton(
                                                    icon = LyraIcons.SkipNext,
                                                    contentDescription = stringResource(R.string.jam_next),
                                                    onClick = onNext,
                                                    contentColor = colors.primaryText,
                                                )
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                if (room.playback.skipVotesRequired > 0) {
                                                    Text(
                                                        text = stringResource(
                                                            R.string.jam_skip_votes,
                                                            room.playback.skipVotes.size,
                                                            room.playback.skipVotesRequired,
                                                        ),
                                                        style = typography.studioTimecode,
                                                        color = colors.secondaryText,
                                                    )
                                                } else {
                                                    Spacer(modifier = Modifier.width(1.dp))
                                                }
                                                LyraButton(
                                                    text = stringResource(R.string.jam_sync_now),
                                                    onClick = if (state.isConnected) onSyncNow else onReconnect,
                                                    style = LyraButtonStyle.Outlined,
                                                    size = LyraButtonSize.Compact,
                                                    leadingIcon = LyraIcons.Refresh,
                                                )
                                            }
                                        } else {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                LyraButton(
                                                    text = stringResource(
                                                        if (state.isLocallyPaused) R.string.jam_resume_sync else R.string.jam_pause_mine,
                                                    ),
                                                    onClick = onToggleLocalPause,
                                                    modifier = Modifier.weight(1f),
                                                    enabled = room.playback.isPlaying || state.isLocallyPaused,
                                                    style = if (state.isLocallyPaused) LyraButtonStyle.Primary else LyraButtonStyle.Tonal,
                                                    size = LyraButtonSize.Compact,
                                                    leadingIcon = if (state.isLocallyPaused) LyraIcons.Play else LyraIcons.Pause,
                                                )
                                                LyraButton(
                                                    text = stringResource(R.string.jam_sync_now),
                                                    onClick = if (state.isConnected) onSyncNow else onReconnect,
                                                    modifier = Modifier.weight(1f),
                                                    style = LyraButtonStyle.Outlined,
                                                    size = LyraButtonSize.Compact,
                                                    leadingIcon = LyraIcons.Refresh,
                                                )
                                            }
                                            if (room.playback.skipVotesRequired > 0) {
                                                Text(
                                                    text = stringResource(
                                                        R.string.jam_skip_votes,
                                                        room.playback.skipVotes.size,
                                                        room.playback.skipVotesRequired,
                                                    ),
                                                    style = typography.studioTimecode,
                                                    color = colors.secondaryText,
                                                )
                                            }
                                        }
                                        val offsetText = if (state.audioOutputOffsetMs > 0L) "+${state.audioOutputOffsetMs}" else "${state.audioOutputOffsetMs}"
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = stringResource(R.string.jam_audio_offset_label, offsetText),
                                                style = typography.studioTimecode,
                                                color = colors.secondaryText,
                                            )
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(spacing.space1),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                LyraButton(
                                                    text = stringResource(R.string.jam_audio_offset_minus),
                                                    onClick = { onAdjustAudioOffset(-10L) },
                                                    style = LyraButtonStyle.Ghost,
                                                    size = LyraButtonSize.Compact,
                                                )
                                                if (state.audioOutputOffsetMs != 0L) {
                                                    LyraButton(
                                                        text = stringResource(R.string.jam_audio_offset_reset),
                                                        onClick = onResetAudioOffset,
                                                        style = LyraButtonStyle.Ghost,
                                                        size = LyraButtonSize.Compact,
                                                    )
                                                }
                                                LyraButton(
                                                    text = stringResource(R.string.jam_audio_offset_plus),
                                                    onClick = { onAdjustAudioOffset(10L) },
                                                    style = LyraButtonStyle.Ghost,
                                                    size = LyraButtonSize.Compact,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Up Next Header + Host Clear button
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = pluralStringResource(
                                R.plurals.lyra_queue_up_next_count,
                                upNext.size,
                                upNext.size,
                            ),
                            style = typography.studioLabel.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.secondaryText,
                        )
                        val hasClearableItems = room.queue.size > 1 || (room.queue.isNotEmpty() && room.currentIndex !in room.queue.indices)
                        if (isHost && hasClearableItems) {
                            LyraButton(
                                text = stringResource(R.string.jam_clear_queue),
                                onClick = onClearQueue,
                                style = LyraButtonStyle.Ghost,
                                size = LyraButtonSize.Compact,
                            )
                        }
                    }
                }

                if (upNext.isEmpty()) {
                    item {
                        LyraEmptyState(
                            title = stringResource(R.string.queue_empty_label),
                            message = stringResource(R.string.jam_queue_empty),
                            icon = LyraIcons.QueueOutline,
                        )
                    }
                } else {
                    items(
                        items = upNext,
                        key = { (_, item) -> item.itemId },
                        contentType = { "jam_queue_item" },
                    ) { (queueIdx, item) ->
                        val available = isTrackAvailable(item.track, localQueue)
                        JamQueueEntryRow(
                            item = item,
                            queueIndex = queueIdx,
                            currentIndex = room.currentIndex,
                            queueSize = room.queue.size,
                            canManageQueue = canControlPlayback,
                            canSelect = canControlPlayback,
                            isAvailable = available,
                            onSelect = { if (canControlPlayback) onSelectTrack(queueIdx) },
                            onMoveUp = { onReorder(queueIdx, queueIdx - 1) },
                            onMoveDown = { onReorder(queueIdx, queueIdx + 1) },
                            onRemove = { onRemoveItem(item) },
                        )
                    }
                }
            } else {
                if (isHost) {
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
                                    text = stringResource(R.string.jam_permissions_title).uppercase(),
                                    style = typography.studioLabel,
                                    color = colors.secondaryText,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.jam_perm_allow_queue),
                                        style = typography.bodySecondary,
                                        color = colors.primaryText,
                                        modifier = Modifier.weight(1f),
                                    )
                                    LyraSwitch(
                                        checked = room.permissions.allowParticipantQueue,
                                        onCheckedChange = { allow ->
                                            onUpdatePermissions(allow, room.permissions.allowParticipantSkip)
                                        },
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.jam_perm_allow_skip),
                                        style = typography.bodySecondary,
                                        color = colors.primaryText,
                                        modifier = Modifier.weight(1f),
                                    )
                                    LyraSwitch(
                                        checked = room.permissions.allowParticipantSkip,
                                        onCheckedChange = { allow ->
                                            onUpdatePermissions(room.permissions.allowParticipantQueue, allow)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                // Participants tab
                items(
                    items = room.participants,
                    key = { it.participantId },
                    contentType = { "jam_participant" },
                ) { participant ->
                    val participantIsHost = participant.participantId == room.hostId || participant.role == "host"
                    val participantIsCoHost = !participantIsHost && participant.role == "cohost"
                    ParticipantCard(
                        participant = participant,
                        isHost = participantIsHost,
                        isCoHost = participantIsCoHost,
                        viewerIsHost = isHost,
                        canTransferHost = state.canTransferHost,
                        isSelf = participant.participantId == state.session?.participantId,
                        onTransferHost = { onTransferHost(participant.participantId) },
                        onSetCoHost = { enabled -> onSetCoHost(participant.participantId, enabled) },
                        onKick = { onKickParticipant(participant.participantId) },
                    )
                }
            }
        }

        // Bottom Equal-Width Footer Pair
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = spacing.pageGutter,
                    end = spacing.pageGutter,
                    top = spacing.space2,
                    bottom = bottomPadding + spacing.space3,
                ),
            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val hasVotedSkip = state.session?.participantId?.let { it in room.playback.skipVotes } == true
            val skipEnabled = room.currentTrack != null && state.isConnected &&
                (canControlPlayback || room.permissions.allowParticipantSkip)
            LyraButton(
                text = stringResource(
                    when {
                        canControlPlayback -> R.string.jam_next
                        hasVotedSkip -> R.string.jam_skip_voted
                        else -> R.string.jam_vote_skip
                    },
                ),
                onClick = if (canControlPlayback) onNext else onVoteSkip,
                style = if (hasVotedSkip && !canControlPlayback) LyraButtonStyle.Tonal else LyraButtonStyle.Outlined,
                leadingIcon = if (hasVotedSkip && !canControlPlayback) LyraIcons.Check else LyraIcons.SkipNext,
                enabled = skipEnabled,
                modifier = Modifier.weight(1f),
            )
            LyraButton(
                text = stringResource(
                    if (canAddSongs) R.string.jam_add_songs else R.string.jam_queue_locked,
                ),
                onClick = onAddSongs,
                style = LyraButtonStyle.Primary,
                leadingIcon = LyraIcons.Add,
                enabled = state.isConnected && canAddSongs,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun JamTabPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography

    Box(
        modifier = modifier
            .clip(LyraShapes.Control)
            .background(if (selected) colors.interactiveAccent else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = typography.actionLabel.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = if (selected) colors.onInteractiveAccent else colors.secondaryText,
        )
    }
}

@Composable
private fun JamQueueEntryRow(
    item: JamQueueItem,
    queueIndex: Int,
    currentIndex: Int,
    queueSize: Int,
    canManageQueue: Boolean,
    canSelect: Boolean,
    isAvailable: Boolean,
    onSelect: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    var menuExpanded by remember { mutableStateOf(false) }

    LyraCard(
        shape = LyraShapes.Card,
        containerColor = colors.surfaceLow,
        borderColor = colors.hairline,
        showHairline = true,
        onClick = if (canSelect) onSelect else null,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.space3, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            LyraArtworkFrame(
                imageModel = item.track.artworkUrl,
                contentDescription = item.track.title,
                size = 44.dp,
                shape = LyraShapes.ArtworkSmall,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = item.track.title,
                    style = typography.titleCompact.copy(fontWeight = FontWeight.Medium),
                    color = colors.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(
                        R.string.jam_track_metadata_line,
                        if (isAvailable) item.addedByName else stringResource(R.string.jam_no_local_match),
                        item.track.artist,
                    ),
                    style = typography.bodySecondary,
                    color = if (isAvailable) colors.secondaryText else colors.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (canManageQueue) {
                Box {
                    LyraIconButton(
                        icon = LyraIcons.MoreVert,
                        contentDescription = item.track.title,
                        onClick = { menuExpanded = true },
                        contentColor = colors.secondaryText,
                        visualSize = 38.dp,
                    )
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        containerColor = colors.surfaceLow,
                    ) {
                        if (queueIndex > currentIndex + 1) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.jam_move_up)) },
                                leadingIcon = { Icon(LyraIcons.MoveUp, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onMoveUp()
                                },
                                colors = MenuDefaults.itemColors(textColor = colors.primaryText, leadingIconColor = colors.secondaryText),
                            )
                        }
                        if (queueIndex < queueSize - 1) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.jam_move_down)) },
                                leadingIcon = { Icon(LyraIcons.MoveDown, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onMoveDown()
                                },
                                colors = MenuDefaults.itemColors(textColor = colors.primaryText, leadingIconColor = colors.secondaryText),
                            )
                        }
                        if (queueIndex != currentIndex) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.jam_remove_track)) },
                                leadingIcon = { Icon(LyraIcons.Delete, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onRemove()
                                },
                                colors = MenuDefaults.itemColors(textColor = colors.error, leadingIconColor = colors.error),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ParticipantCard(
    participant: JamParticipant,
    isHost: Boolean,
    isCoHost: Boolean,
    viewerIsHost: Boolean,
    canTransferHost: Boolean,
    isSelf: Boolean,
    onTransferHost: () -> Unit,
    onSetCoHost: (Boolean) -> Unit,
    onKick: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    var menuExpanded by remember { mutableStateOf(false) }

    val playbackBadgeText = when (participant.playbackStatus) {
        "buffering" -> stringResource(R.string.jam_status_buffering)
        "unavailable" -> stringResource(R.string.jam_status_unavailable)
        else -> null
    }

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
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.space3),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (isHost) colors.tonalAccentContainer else colors.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = lyraJamInitials(participant.displayName),
                        style = typography.titleCompact.copy(fontWeight = FontWeight.SemiBold),
                        color = if (isHost) colors.onTonalAccentContainer else colors.primaryText,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = participant.displayName,
                        style = typography.titleCompact,
                        color = colors.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (participant.connected) {
                            stringResource(R.string.jam_connected)
                        } else {
                            stringResource(R.string.jam_disconnected)
                        },
                        style = typography.bodySecondary,
                        color = if (participant.connected) colors.success else colors.secondaryText,
                    )
                }
                if (playbackBadgeText != null) {
                    LyraBadge(
                        text = playbackBadgeText,
                        tone = if (participant.playbackStatus == "unavailable") {
                            LyraBadgeTone.Error
                        } else {
                            LyraBadgeTone.Neutral
                        },
                    )
                }
                if (isHost) {
                    LyraBadge(
                        text = stringResource(R.string.jam_host),
                        tone = LyraBadgeTone.IrisTonal,
                    )
                } else if (isCoHost) {
                    LyraBadge(
                        text = stringResource(R.string.jam_cohost),
                        tone = LyraBadgeTone.IrisTonal,
                    )
                }
                if (viewerIsHost && !isHost && !isSelf) {
                    Box {
                        LyraIconButton(
                            icon = LyraIcons.MoreVert,
                            contentDescription = participant.displayName,
                            onClick = { menuExpanded = true },
                            contentColor = colors.secondaryText,
                            visualSize = 36.dp,
                        )
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            containerColor = colors.surfaceLow,
                        ) {
                            if (canTransferHost && participant.connected) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.jam_transfer_host)) },
                                    leadingIcon = { Icon(LyraIcons.Person, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        onTransferHost()
                                    },
                                    colors = MenuDefaults.itemColors(
                                        textColor = colors.primaryText,
                                        leadingIconColor = colors.secondaryText,
                                    ),
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.jam_kick_participant)) },
                                leadingIcon = { Icon(LyraIcons.Delete, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onKick()
                                },
                                colors = MenuDefaults.itemColors(
                                    textColor = colors.error,
                                    leadingIconColor = colors.error,
                                ),
                            )
                        }
                    }
                }
            }
            if (viewerIsHost && !isHost && !isSelf) {
                LyraButton(
                    text = stringResource(if (isCoHost) R.string.jam_remove_cohost else R.string.jam_make_cohost),
                    onClick = { onSetCoHost(!isCoHost) },
                    modifier = Modifier.fillMaxWidth(),
                    style = if (isCoHost) LyraButtonStyle.Outlined else LyraButtonStyle.Tonal,
                    size = LyraButtonSize.Compact,
                    leadingIcon = LyraIcons.Person,
                )
            }
        }
    }
}

@Composable
private fun JamBannerCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    isError: Boolean,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    LyraCard(
        shape = LyraShapes.Card,
        containerColor = if (isError) colors.errorContainer else colors.surfaceLow,
        borderColor = if (isError) colors.error.copy(alpha = 0.4f) else colors.hairline,
        showHairline = true,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.space3),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.space2),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isError) colors.error else colors.interactiveAccent,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = text,
                style = typography.bodySecondary,
                color = colors.primaryText,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LyraJamAddSongsSheet(
    songs: List<Song>,
    onSearch: suspend (String) -> List<Song>,
    onDismiss: () -> Unit,
    onAdd: (List<Song>) -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    val selectedSongs = remember { mutableStateMapOf<String, Song>() }
    var searchQuery by remember { mutableStateOf("") }
    var catalogResults by remember { mutableStateOf<List<Song>>(emptyList()) }

    LaunchedEffect(searchQuery) {
        val clean = searchQuery.trim()
        if (clean.length < 2) {
            catalogResults = emptyList()
            return@LaunchedEffect
        }
        delay(300L)
        catalogResults = onSearch(clean)
    }

    val filtered = remember(songs, catalogResults, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            songs.sortedByDescending { it.duration > 0L }.distinctBy(Song::id)
        } else {
            val localMatches = songs.filter {
                it.title.contains(q, ignoreCase = true) || it.displayArtist.contains(q, ignoreCase = true)
            }
            (catalogResults + localMatches)
                .sortedByDescending { it.duration > 0L }
                .distinctBy(Song::id)
        }
    }

    LyraModalSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.jam_pick_songs),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .padding(horizontal = spacing.pageGutter)
                .padding(bottom = spacing.space5),
            verticalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            LyraSearchField(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = stringResource(R.string.jam_search_catalog_hint),
            )

            if (filtered.isEmpty()) {
                Text(
                    text = stringResource(R.string.jam_no_tracks_available),
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                    modifier = Modifier.padding(vertical = spacing.space4),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(spacing.space1),
                ) {
                    items(
                        items = filtered,
                        key = { it.id },
                        contentType = { "jam_picker_track" },
                    ) { song ->
                        val checked = selectedSongs.containsKey(song.id)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(LyraShapes.Control)
                                .clickable {
                                    if (checked) selectedSongs.remove(song.id) else selectedSongs[song.id] = song
                                }
                                .padding(horizontal = spacing.space2, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    if (isChecked) selectedSongs[song.id] = song
                                    else selectedSongs.remove(song.id)
                                },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = colors.interactiveAccent,
                                    checkmarkColor = colors.onInteractiveAccent,
                                ),
                            )
                            LyraArtworkFrame(
                                imageModel = song.albumArtUriString,
                                contentDescription = null,
                                size = 44.dp,
                                shape = LyraShapes.ArtworkSmall,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = song.title,
                                    style = typography.titleCompact,
                                    color = colors.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = song.displayArtist,
                                    style = typography.bodySecondary,
                                    color = colors.secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (song.duration > 0L) {
                                Text(
                                    text = formatDuration(song.duration),
                                    style = typography.studioTimecode,
                                    color = colors.tertiaryText,
                                )
                            }
                        }
                    }
                }
            }

            val addBaseLabel = stringResource(R.string.jam_add_selected)
            LyraButton(
                text = if (selectedSongs.isEmpty()) addBaseLabel else "$addBaseLabel (${selectedSongs.size})",
                onClick = { onAdd(selectedSongs.values.toList()) },
                enabled = selectedSongs.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
