package app.lyra.music.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lyra.music.R
import app.lyra.music.data.Music
import app.lyra.music.data.playlist.PlaylistKind
import app.lyra.music.ui.state.LyraLibraryActions
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.state.LyraModelLibraryFacade
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import coil.compose.AsyncImage
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Creation and editing use the same account form; device-only lists remain available explicitly. */
@Composable
internal fun SpotifyPlaylistEditor(
    libraryFacade: LyraModelLibraryFacade,
    accountFacade: LyraModelAccountAndSettingsFacade,
    playlist: Music? = null,
    initialItem: Music? = null,
    onDismiss: () -> Unit,
    onSaved: (Music?) -> Unit = {},
) {
    val context = LocalContext.current
    val coverFailure = stringResource(R.string.spotify_playlist_cover_retry)
    val saveFailure = stringResource(R.string.spotify_playlist_failed)
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(playlist?.title.orEmpty()) }
    val discovery by accountFacade.discovery.collectAsStateWithLifecycle()
    val signedIn = discovery.spotifyEnabled
    val google by accountFacade.youtubeAccount.collectAsStateWithLifecycle()
    val youTubeAllowed = playlist == null && google != null && (initialItem == null || initialItem.id.startsWith("ytm:"))
    var destination by remember { mutableStateOf(if (signedIn) PlaylistKind.Spotify else PlaylistKind.MultiService) }
    val local = destination == PlaylistKind.MultiService
    val youTube = destination == PlaylistKind.YouTubeMusic
    var published by remember { mutableStateOf(false) }
    var knownVisibility by remember { mutableStateOf(playlist == null) }
    var image by remember { mutableStateOf<Uri?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) image = uri }
    LaunchedEffect(playlist?.id) {
        if (playlist != null) {
            try {
                published = libraryFacade.isSpotifyPlaylistPublished(playlist.id)
                knownVisibility = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message
            }
        }
    }

    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraDialog(
        title = stringResource(if (playlist == null) R.string.spotify_playlist_new else R.string.spotify_playlist_edit),
        confirmLabel = stringResource(R.string.action_save),
        confirmEnabled = !busy && name.isNotBlank() && (local || knownVisibility),
        confirmLoading = busy,
        onConfirm = {
            busy = true
            error = null
            scope.launch {
                try {
                    val jpeg = if (image != null) withContext(Dispatchers.IO) { playlistJpeg(context, checkNotNull(image)) } else null
                    val tracks = initialItem?.let { libraryFacade.tracksOf(it) }.orEmpty()
                    if (local) {
                        val created = libraryFacade.createLocalPlaylistWithTracks(name.trim(), tracks)
                        if (jpeg != null) libraryFacade.setLocalPlaylistCover(created.id, jpeg)
                        onSaved(libraryFacade.findLocalPlaylist(created.id)?.asMusic() ?: created.asMusic())
                        onDismiss()
                    } else if (youTube) {
                        onSaved(libraryFacade.createYouTubePlaylist(name, tracks, published))
                        onDismiss()
                    } else {
                        val created = if (playlist == null) {
                            libraryFacade.createSpotifyPlaylist(name, tracks, published)
                        } else {
                            playlist.also {
                                if (name.trim() != it.title) libraryFacade.renameSpotifyPlaylist(it.id, name)
                                libraryFacade.setSpotifyPlaylistPublished(it.id, published)
                            }
                        }
                        try {
                            if (jpeg != null) libraryFacade.setSpotifyPlaylistCover(created.id, jpeg)
                        } catch (failure: Exception) {
                            if (failure is CancellationException) throw failure
                            accountFacade.showMessage(coverFailure)
                        }
                        libraryFacade.notifySpotifyPlaylistChanged(created.copy(title = name.trim()))
                        onSaved(created)
                        onDismiss()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error = failure.message ?: saveFailure
                } finally {
                    busy = false
                }
            }
        },
        onDismissRequest = { if (!busy) onDismiss() },
        dismissLabel = if (!busy) stringResource(R.string.action_cancel) else null,
        extraContent = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(spacing.space3),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(100) },
                    label = { Text(stringResource(R.string.playlist_name)) },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                val choices = buildList {
                    if (signedIn) add(PlaylistKind.Spotify to R.string.spotify_playlist_account)
                    if (youTubeAllowed) add(PlaylistKind.YouTubeMusic to R.string.youtube_playlist_account)
                    add(PlaylistKind.MultiService to R.string.spotify_playlist_device)
                }
                if (playlist == null && choices.size > 1) {
                    choices.forEach { (kind, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(LyraShapes.Control)
                                .clickable(enabled = !busy) { destination = kind },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(destination == kind, { if (!busy) destination = kind }, enabled = !busy)
                            Text(
                                text = stringResource(label),
                                style = typography.bodyPrimary,
                                color = colors.primaryText,
                            )
                        }
                    }
                }
                if (!youTube) {
                    if (image != null || playlist?.imageUrl != null) {
                        AsyncImage(
                            model = image ?: playlist?.imageUrl,
                            contentDescription = null,
                            modifier = Modifier
                                .size(96.dp)
                                .clip(LyraShapes.ArtworkCard),
                        )
                    }
                    LyraButton(
                        text = stringResource(R.string.spotify_playlist_cover),
                        onClick = { picker.launch("image/*") },
                        enabled = !busy,
                        size = LyraButtonSize.Compact,
                        style = LyraButtonStyle.Outlined,
                    )
                }
                if (!local) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(if (youTube) R.string.youtube_playlist_public else R.string.spotify_playlist_profile),
                            style = typography.bodyPrimary,
                            color = colors.primaryText,
                            modifier = Modifier.weight(1f),
                        )
                        LyraSwitch(
                            checked = published,
                            onCheckedChange = { published = it },
                            enabled = !busy && knownVisibility,
                        )
                    }
                }
                error?.let {
                    Text(it, style = typography.bodySecondary, color = colors.error)
                }
                if (busy) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.interactiveAccent,
                        trackColor = colors.surfaceHighest,
                    )
                }
            }
        },
    )
}

internal fun playlistJpeg(context: android.content.Context, uri: Uri): ByteArray {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri).use { requireNotNull(it); BitmapFactory.decodeStream(it, null, bounds) }
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Image illisible." }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1200) sample *= 2
    val bitmap = resolver.openInputStream(uri).use { input ->
        BitmapFactory.decodeStream(requireNotNull(input), null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: error("Image illisible.")
    val orientation = runCatching {
        resolver.openInputStream(uri).use { ExifInterface(requireNotNull(it)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_ORIENTATION.let { _ -> ExifInterface.ORIENTATION_NORMAL }) }
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val matrix = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
        }
    }
    val oriented = if (matrix.isIdentity) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    try {
        val side = minOf(oriented.width, oriented.height)
        val crop = Bitmap.createBitmap(oriented, (oriented.width - side) / 2, (oriented.height - side) / 2, side, side)
        val square = Bitmap.createScaledBitmap(crop, 640, 640, true)
        return try { ByteArrayOutputStream().also { square.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray() }
        finally { if (square !== crop) square.recycle(); if (crop !== oriented) crop.recycle() }
    } finally { if (oriented !== bitmap) oriented.recycle(); bitmap.recycle() }
}

/** Name and cover of a multi-service playlist. */
@Composable
internal fun LocalPlaylistEditor(libraryFacade: LyraLibraryActions, playlist: Music, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saveFailure = stringResource(R.string.spotify_playlist_failed)
    val stored = libraryFacade.findLocalPlaylist(playlist.id)
    var name by remember { mutableStateOf(playlist.title) }
    var image by remember { mutableStateOf<Uri?>(null) }
    var removeCover by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            image = uri
            removeCover = false
        }
    }
    val shown: Any? = image ?: if (removeCover) null else stored?.cover

    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraDialog(
        title = stringResource(R.string.spotify_playlist_edit_local),
        confirmLabel = stringResource(R.string.action_save),
        confirmEnabled = !busy && name.isNotBlank(),
        confirmLoading = busy,
        onConfirm = {
            busy = true
            scope.launch {
                try {
                    if (name.trim() != playlist.title) libraryFacade.renameLocalPlaylist(playlist.id, name)
                    val picked = image
                    when {
                        picked != null -> libraryFacade.setLocalPlaylistCover(playlist.id, withContext(Dispatchers.IO) { playlistJpeg(context, picked) })
                        removeCover -> libraryFacade.setLocalPlaylistCover(playlist.id, null)
                    }
                    onDismiss()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error = failure.message ?: saveFailure
                } finally {
                    busy = false
                }
            }
        },
        onDismissRequest = { if (!busy) onDismiss() },
        dismissLabel = if (!busy) stringResource(R.string.action_cancel) else null,
        extraContent = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(spacing.space3),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(100) },
                    label = { Text(stringResource(R.string.playlist_name)) },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (shown != null) {
                    AsyncImage(
                        model = shown,
                        contentDescription = null,
                        modifier = Modifier
                            .size(96.dp)
                            .clip(LyraShapes.ArtworkCard),
                    )
                }
                LyraButton(
                    text = stringResource(R.string.spotify_playlist_cover),
                    onClick = { picker.launch("image/*") },
                    enabled = !busy,
                    size = LyraButtonSize.Compact,
                    style = LyraButtonStyle.Outlined,
                )
                if (shown != null) {
                    LyraButton(
                        text = stringResource(R.string.playlist_cover_remove),
                        onClick = { image = null; removeCover = true },
                        enabled = !busy,
                        size = LyraButtonSize.Compact,
                        style = LyraButtonStyle.Ghost,
                    )
                }
                error?.let { Text(it, style = typography.bodySecondary, color = colors.error) }
                if (busy) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.interactiveAccent,
                        trackColor = colors.surfaceHighest,
                    )
                }
            }
        },
    )
}

/** Name and visibility of a playlist on the Google account. YouTube Music sets its cover from the tracks. */
@Composable
internal fun YouTubePlaylistEditor(libraryFacade: LyraLibraryActions, playlist: Music, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val saveFailure = stringResource(R.string.spotify_playlist_failed)
    var name by remember { mutableStateOf(playlist.title) }
    var public by remember { mutableStateOf(false) }
    var known by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(playlist.id) {
        try {
            public = libraryFacade.isYouTubePlaylistPublic(playlist)
            known = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: saveFailure
        }
    }

    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraDialog(
        title = stringResource(R.string.youtube_playlist_edit),
        confirmLabel = stringResource(R.string.action_save),
        confirmEnabled = !busy && known && name.isNotBlank(),
        confirmLoading = busy,
        onConfirm = {
            busy = true
            error = null
            scope.launch {
                try {
                    libraryFacade.editYouTubePlaylist(playlist, name, public)
                    onDismiss()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error = failure.message ?: saveFailure
                } finally {
                    busy = false
                }
            }
        },
        onDismissRequest = { if (!busy) onDismiss() },
        dismissLabel = if (!busy) stringResource(R.string.action_cancel) else null,
        extraContent = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(spacing.space3),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(150) },
                    label = { Text(stringResource(R.string.playlist_name)) },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.youtube_playlist_public),
                        style = typography.bodyPrimary,
                        color = colors.primaryText,
                        modifier = Modifier.weight(1f),
                    )
                    LyraSwitch(
                        checked = public,
                        onCheckedChange = { public = it },
                        enabled = !busy && known,
                    )
                }
                error?.let { Text(it, style = typography.bodySecondary, color = colors.error) }
                if (busy || (!known && error == null)) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.interactiveAccent,
                        trackColor = colors.surfaceHighest,
                    )
                }
            }
        },
    )
}
