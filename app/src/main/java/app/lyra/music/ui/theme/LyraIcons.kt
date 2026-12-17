package app.lyra.music.ui.theme

import androidx.annotation.DrawableRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SurroundSound
import androidx.compose.material.icons.outlined.SwipeLeft
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.ui.graphics.vector.ImageVector
import app.lyra.music.R

/**
 * Unified Android icon registry for LYRA built on Material Icons Rounded & Outlined.
 *
 * Replaces Apple SF Symbols (`sfsymbols-android`) while enforcing consistent Filled-vs-Outline
 * hierarchy (Filled for active selection, play/pause, favorite, pin; Outlined for secondary chrome).
 */
object LyraIcons {
    // Primary Navigation (Unselected Outline / Selected Filled)
    val ListenOutline: ImageVector = Icons.Outlined.Home
    val ListenFilled: ImageVector = Icons.Rounded.Home
    val DiscoverOutline: ImageVector = Icons.Outlined.Explore
    val DiscoverFilled: ImageVector = Icons.Rounded.Explore
    val Search: ImageVector = Icons.Rounded.Search
    val JamOutline: ImageVector = Icons.Outlined.Groups
    val JamFilled: ImageVector = Icons.Rounded.Groups
    val ShelfOutline: ImageVector = Icons.Outlined.LibraryMusic
    val ShelfFilled: ImageVector = Icons.Rounded.LibraryMusic
    val Podcasts: ImageVector = Icons.Rounded.Podcasts

    // Playback & Transport
    val Play: ImageVector = Icons.Rounded.PlayArrow
    val Pause: ImageVector = Icons.Rounded.Pause
    val SkipNext: ImageVector = Icons.Rounded.SkipNext
    val SkipPrevious: ImageVector = Icons.Rounded.SkipPrevious
    val Shuffle: ImageVector = Icons.Rounded.Shuffle
    val Repeat: ImageVector = Icons.Rounded.Repeat
    val RepeatOne: ImageVector = Icons.Rounded.RepeatOne
    val Queue: ImageVector = Icons.AutoMirrored.Rounded.QueueMusic
    val QueueOutline: ImageVector = Icons.AutoMirrored.Outlined.QueueMusic
    val Lyrics: ImageVector = Icons.Rounded.Lyrics
    val Equalizer: ImageVector = Icons.Rounded.Equalizer
    val Waveform: ImageVector = Icons.Rounded.GraphicEq
    val Radio: ImageVector = Icons.Rounded.Radio

    // Library & Interactive Actions
    val Favorite: ImageVector = Icons.Rounded.Favorite
    val FavoriteOutline: ImageVector = Icons.Rounded.FavoriteBorder
    val Pin: ImageVector = Icons.Rounded.PushPin
    val PinOutline: ImageVector = Icons.Outlined.PushPin
    val Download: ImageVector = Icons.Outlined.DownloadForOffline
    val Downloaded: ImageVector = Icons.Rounded.DownloadDone
    val Add: ImageVector = Icons.Rounded.Add
    val PlaylistAdd: ImageVector = Icons.AutoMirrored.Rounded.PlaylistAdd
    val PlaylistPlay: ImageVector = Icons.AutoMirrored.Rounded.PlaylistPlay
    val Share: ImageVector = Icons.Rounded.Share
    val Delete: ImageVector = Icons.Outlined.Delete
    val Edit: ImageVector = Icons.Outlined.Edit
    val Check: ImageVector = Icons.Rounded.Check
    val CheckCircle: ImageVector = Icons.Rounded.CheckCircle
    val Undo: ImageVector = Icons.AutoMirrored.Rounded.Undo
    val DragHandle: ImageVector = Icons.Rounded.DragHandle
    val MoveUp: ImageVector = Icons.Rounded.KeyboardArrowUp
    val MoveDown: ImageVector = Icons.Rounded.KeyboardArrowDown
    val MoreVert: ImageVector = Icons.Rounded.MoreVert
    val MoreHoriz: ImageVector = Icons.Rounded.MoreHoriz

    // Navigation & Dialog Controls
    val Back: ImageVector = Icons.AutoMirrored.Rounded.ArrowBack
    val Forward: ImageVector = Icons.AutoMirrored.Rounded.ArrowForward
    val ChevronRight: ImageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight
    val ChevronDown: ImageVector = Icons.Rounded.KeyboardArrowDown
    val ChevronUp: ImageVector = Icons.Rounded.KeyboardArrowUp
    val Close: ImageVector = Icons.Rounded.Close
    val ClearInput: ImageVector = Icons.Rounded.Cancel

    // Chrome, Settings, Media Types & Connectivity
    val History: ImageVector = Icons.Rounded.History
    val SettingsOutline: ImageVector = Icons.Outlined.Settings
    val SettingsFilled: ImageVector = Icons.Rounded.Settings
    val Person: ImageVector = Icons.Outlined.Person
    val AccountCircle: ImageVector = Icons.Outlined.AccountCircle
    val Sort: ImageVector = Icons.Rounded.SwapVert
    val Transfer: ImageVector = Icons.Rounded.SwapHoriz
    val Tune: ImageVector = Icons.Rounded.Tune
    val Cast: ImageVector = Icons.Rounded.Cast
    val Timer: ImageVector = Icons.Outlined.Timer
    val Storage: ImageVector = Icons.Outlined.Storage
    val Folder: ImageVector = Icons.Outlined.Folder
    val Album: ImageVector = Icons.Outlined.Album
    val AudioFile: ImageVector = Icons.Outlined.AudioFile
    val MusicNote: ImageVector = Icons.Rounded.MusicNote
    val HighQuality: ImageVector = Icons.Outlined.HighQuality
    val Headphones: ImageVector = Icons.Rounded.Headphones
    val Phone: ImageVector = Icons.Rounded.PhoneAndroid
    val Speaker: ImageVector = Icons.Rounded.Speaker
    val Tv: ImageVector = Icons.Rounded.Tv
    val Link: ImageVector = Icons.Rounded.Link
    val Lock: ImageVector = Icons.Outlined.Lock
    val Refresh: ImageVector = Icons.Rounded.Refresh
    val Wifi: ImageVector = Icons.Rounded.Wifi
    val WifiOff: ImageVector = Icons.Rounded.WifiOff
    val Bluetooth: ImageVector = Icons.Rounded.Bluetooth
    val BluetoothDisabled: ImageVector = Icons.Rounded.BluetoothDisabled
    val VolumeUp: ImageVector = Icons.AutoMirrored.Rounded.VolumeUp
    val VolumeDown: ImageVector = Icons.AutoMirrored.Rounded.VolumeDown
    val JamRoomOutline: ImageVector = Icons.Outlined.Groups
    val JamRoomFilled: ImageVector = Icons.Rounded.Groups
    val Error: ImageVector = Icons.Outlined.ErrorOutline
    val CloudOff: ImageVector = Icons.Outlined.CloudOff
    val Warning: ImageVector = Icons.Outlined.WarningAmber
    val Visibility: ImageVector = Icons.Outlined.Visibility
    val VisibilityOff: ImageVector = Icons.Outlined.VisibilityOff
    val BugReport: ImageVector = Icons.Outlined.BugReport
    val DarkMode: ImageVector = Icons.Outlined.DarkMode
    val LightMode: ImageVector = Icons.Outlined.LightMode
    val Palette: ImageVector = Icons.Outlined.Palette
    val Image: ImageVector = Icons.Outlined.Image
    val Info: ImageVector = Icons.Outlined.Info
    val Cellular: ImageVector = Icons.Outlined.SignalCellularAlt
    val SwipeLeft: ImageVector = Icons.Outlined.SwipeLeft
    val Vibration: ImageVector = Icons.Outlined.Vibration
    val UnfoldMore: ImageVector = Icons.Rounded.UnfoldMore
    val Schedule: ImageVector = Icons.Outlined.Schedule
    val TableChart: ImageVector = Icons.Outlined.TableChart
    val Mic: ImageVector = Icons.Rounded.Mic
    val SurroundSound: ImageVector = Icons.Outlined.SurroundSound

    // Preserved Vector Drawable Resources
    @DrawableRes val BrandMarkRes: Int = R.drawable.ic_lyra_mark
    @DrawableRes val SpotifyLogoRes: Int = R.drawable.ic_source_spotify
    @DrawableRes val YouTubeMusicLogoRes: Int = R.drawable.ic_source_youtube_music
    @DrawableRes val ArtworkPlaceholderRes: Int = R.drawable.ic_music_placeholder
}
