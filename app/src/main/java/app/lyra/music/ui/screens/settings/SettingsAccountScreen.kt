package app.lyra.music.ui.screens.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import app.lyra.music.R
import app.lyra.music.ui.navigation.Screen
import app.lyra.music.ui.navigation.navigateSafely
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraTheme

@Composable
internal fun AccountSettings(
    accountFacade: LyraModelAccountAndSettingsFacade,
    navController: NavHostController,
) {
    val context = LocalContext.current
    val colors = LyraTheme.colors
    val discovery by accountFacade.discovery.collectAsStateWithLifecycle()
    val google by accountFacade.youtubeAccount.collectAsStateWithLifecycle()
    val spotifyProfile by accountFacade.spotifyProfile.collectAsStateWithLifecycle()
    var confirmSpotify by remember { mutableStateOf(false) }
    var confirmGoogle by remember { mutableStateOf(false) }

    SettingsScaffold(stringResource(R.string.settings_accounts_title), navController) {
        SettingsSection(title = null) {
            if (discovery.spotifyEnabled) {
                SettingsAccountRow(
                    title = spotifyProfile?.displayName ?: stringResource(R.string.search_source_spotify),
                    subtitle = stringResource(R.string.search_source_spotify),
                    picture = { AccountPicture(spotifyProfile?.imageUrl) },
                    onClick = null,
                )
            } else {
                SettingsItem(
                    title = stringResource(R.string.settings_account_signin_title),
                    subtitle = stringResource(R.string.settings_account_signin_subtitle),
                    leadingIcon = { Icon(LyraIcons.AccountCircle, null, tint = colors.secondaryText) },
                    onClick = { accountFacade.showSignIn() },
                    trailingIcon = { SettingsChevron() },
                )
            }
            val account = google
            if (account != null) {
                SettingsAccountRow(
                    title = account.name,
                    subtitle = account.handle.ifBlank { stringResource(R.string.search_source_youtube) },
                    picture = { AccountPicture(account.photoUrl) },
                    onClick = { accountFacade.refreshYouTubeLibrary() },
                )
            } else {
                SettingsItem(
                    title = stringResource(R.string.google_connect_title),
                    subtitle = stringResource(R.string.google_connect_subtitle),
                    leadingIcon = { Icon(LyraIcons.AccountCircle, null, tint = colors.secondaryText) },
                    onClick = { navController.navigateSafely(Screen.GoogleSignIn.route) },
                    trailingIcon = { SettingsChevron() },
                )
            }
        }
        SettingsSection(
            title = stringResource(R.string.settings_section_links),
            footer = stringResource(R.string.settings_spotify_links_subtitle),
        ) {
            SettingsItem(
                title = stringResource(R.string.settings_spotify_links_title),
                subtitle = "",
                leadingIcon = { Icon(LyraIcons.Link, null, tint = colors.secondaryText) },
                onClick = {
                    val packageUri = Uri.fromParts("package", context.packageName, null)
                    val preferredLinks = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, packageUri)
                    } else {
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
                    }
                    runCatching { context.startActivity(preferredLinks) }.onFailure {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
                        }
                    }
                },
                trailingIcon = { SettingsChevron() },
            )
        }
        if (discovery.spotifyEnabled || google != null) {
            SettingsSection(title = null) {
                if (discovery.spotifyEnabled) {
                    SettingsDestructiveRow(stringResource(R.string.settings_logout_spotify)) { confirmSpotify = true }
                }
                if (google != null) {
                    SettingsDestructiveRow(stringResource(R.string.google_disconnect_title)) { confirmGoogle = true }
                }
            }
        }
    }
    if (confirmSpotify) {
        SettingsConfirmDialog(
            title = stringResource(R.string.settings_logout_confirm),
            text = stringResource(R.string.settings_logout_subtitle),
            confirm = stringResource(R.string.settings_logout_title),
            onConfirm = { accountFacade.disconnectSpotify() },
            onDismiss = { confirmSpotify = false },
        )
    }
    if (confirmGoogle) {
        SettingsConfirmDialog(
            title = stringResource(R.string.google_disconnect_confirm),
            text = stringResource(R.string.google_disconnect_subtitle),
            confirm = stringResource(R.string.google_disconnect_action),
            onConfirm = { accountFacade.disconnectYouTubeGoogle() },
            onDismiss = { confirmGoogle = false },
        )
    }
}
