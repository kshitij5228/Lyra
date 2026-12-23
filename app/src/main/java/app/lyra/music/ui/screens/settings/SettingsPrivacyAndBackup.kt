package app.lyra.music.ui.screens.settings

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import app.lyra.music.R
import app.lyra.music.data.preferences.AppSettings
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.PrivacyPolicyLink
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.utils.AppLocales
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PrivacySettings(
    accountFacade: LyraModelAccountAndSettingsFacade,
    navController: NavHostController,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = LyraTheme.colors
    val searchHistory by accountFacade.searchHistory.collectAsStateWithLifecycle()
    val listeningHistory by accountFacade.listeningHistory.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        accountFacade.loadListeningHistory()
    }
    var confirmClearSearch by remember { mutableStateOf(false) }
    var confirmClearListening by remember { mutableStateOf(false) }
    val clearedText = stringResource(R.string.lyra_privacy_cleared_feedback)

    SettingsScaffold(stringResource(R.string.settings_privacy_title), navController) {
        SettingsSection(title = stringResource(R.string.lyra_privacy_history_section)) {
            ActionSettingsItem(
                title = stringResource(R.string.lyra_privacy_clear_search_title),
                subtitle = stringResource(R.string.lyra_privacy_clear_search_subtitle, searchHistory.size),
                icon = { Icon(LyraIcons.Search, null, tint = colors.secondaryText) },
                primaryActionLabel = stringResource(R.string.common_clear),
                onPrimaryAction = { confirmClearSearch = true },
                enabled = searchHistory.isNotEmpty(),
            )
            ActionSettingsItem(
                title = stringResource(R.string.lyra_privacy_clear_listening_title),
                subtitle = stringResource(R.string.lyra_privacy_clear_listening_subtitle, listeningHistory.size),
                icon = { Icon(LyraIcons.History, null, tint = colors.secondaryText) },
                primaryActionLabel = stringResource(R.string.common_clear),
                onPrimaryAction = { confirmClearListening = true },
                enabled = listeningHistory.isNotEmpty(),
            )
        }

        SettingsSection(title = stringResource(R.string.lyra_privacy_storage_section)) {
            SettingsCardRow(
                title = stringResource(R.string.lyra_privacy_zero_telemetry_title),
                subtitle = stringResource(R.string.lyra_privacy_zero_telemetry_subtitle),
                icon = LyraIcons.Lock,
            )
        }
        PrivacyPolicyLink()
    }

    if (confirmClearSearch) {
        SettingsConfirmDialog(
            title = stringResource(R.string.lyra_privacy_clear_search_confirm_title),
            text = stringResource(R.string.lyra_privacy_clear_search_confirm_body),
            confirm = stringResource(R.string.common_clear),
            onConfirm = {
                accountFacade.clearSearchHistory()
                Toast.makeText(context, clearedText, Toast.LENGTH_SHORT).show()
            },
            onDismiss = { confirmClearSearch = false },
        )
    }
    if (confirmClearListening) {
        SettingsConfirmDialog(
            title = stringResource(R.string.lyra_privacy_clear_listening_confirm_title),
            text = stringResource(R.string.lyra_privacy_clear_listening_confirm_body),
            confirm = stringResource(R.string.common_clear),
            onConfirm = {
                scope.launch {
                    withContext(Dispatchers.IO) {
                        accountFacade.clearListeningHistoryAndTaste()
                    }
                    Toast.makeText(context, clearedText, Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { confirmClearListening = false },
        )
    }
}

@Composable
internal fun DiagnosticsSettings(
    accountFacade: LyraModelAccountAndSettingsFacade,
    navController: NavHostController,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = LyraTheme.colors
    var report by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableLongStateOf(0L) }
    LaunchedEffect(revision) { report = null; report = accountFacade.buildDiagnosticReport() }
    val copied = stringResource(R.string.diagnostics_copied)
    val chooser = stringResource(R.string.diagnostics_share_action)

    SettingsScaffold(stringResource(R.string.diagnostics_title), navController) {
        Text(
            text = stringResource(R.string.diagnostics_description),
            style = LyraTheme.typography.bodySecondary,
            color = colors.secondaryText,
        )
        SettingsSection(title = null) {
            ActionSettingsItem(
                title = stringResource(R.string.diagnostics_send_title),
                subtitle = stringResource(R.string.diagnostics_send_subtitle),
                icon = { Icon(LyraIcons.BugReport, null, tint = colors.secondaryText) },
                primaryActionLabel = stringResource(R.string.diagnostics_share_action),
                onPrimaryAction = {
                    val text = report ?: return@ActionSettingsItem
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "LYRA diagnostic report")
                        .putExtra(Intent.EXTRA_TEXT, text)
                    context.startActivity(Intent.createChooser(send, chooser))
                },
                secondaryActionLabel = stringResource(R.string.diagnostics_copy_action),
                onSecondaryAction = {
                    val text = report ?: return@ActionSettingsItem
                    context.getSystemService(android.content.ClipboardManager::class.java)
                        ?.setPrimaryClip(android.content.ClipData.newPlainText("LYRA diagnostic report", text))
                    Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
                },
                enabled = report != null,
            )
            ActionSettingsItem(
                title = stringResource(R.string.diagnostics_clear_title),
                subtitle = stringResource(R.string.diagnostics_clear_subtitle),
                icon = { Icon(LyraIcons.Refresh, null, tint = colors.secondaryText) },
                primaryActionLabel = stringResource(R.string.diagnostics_clear_action),
                onPrimaryAction = { scope.launch { accountFacade.clearDiagnostics(); revision++ } },
            )
        }
        LyraCard(
            containerColor = colors.surfaceLow,
            shape = LyraShapes.Card,
            modifier = Modifier.fillMaxWidth(),
        ) {
            SelectionContainer {
                Text(
                    text = report ?: stringResource(R.string.diagnostics_loading),
                    modifier = Modifier.padding(12.dp),
                    style = LyraTheme.typography.bodySecondary,
                    fontFamily = FontFamily.Monospace,
                    color = colors.primaryText,
                )
            }
        }
    }
}

@Composable
internal fun BackupSettings(
    accountFacade: LyraModelAccountAndSettingsFacade,
    navController: NavHostController,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = LyraTheme.colors
    val exported = stringResource(R.string.backup_exported)
    val restored = stringResource(R.string.backup_restored)
    val failed = stringResource(R.string.backup_failed)
    val resetDone = stringResource(R.string.lyra_backup_reset_done)
    val autoBackupSaved = stringResource(R.string.history_auto_backup_saved)
    val autoBackupRestored = stringResource(R.string.backup_restored)
    val autoBackupUpToDate = stringResource(R.string.history_auto_backup_up_to_date)
    val autoBackupMissing = stringResource(R.string.history_auto_backup_missing)
    val autoBackupFailed = stringResource(R.string.history_auto_backup_failed)
    val autoBackupFolderUri by accountFacade.historyBackupFolderUri.collectAsStateWithLifecycle()
    val autoBackupFolderLabel = remember(autoBackupFolderUri) { accountFacade.historyBackupFolderLabel() }
    var confirmReset by remember { mutableStateOf(false) }

    val historyFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            val persisted = runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }.isSuccess || runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }.isSuccess
            if (!persisted) {
                Toast.makeText(context, autoBackupFailed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val didRestore = runCatching { accountFacade.configureHistoryBackupFolder(uri) }.getOrNull()
            val message = when (didRestore) {
                true -> autoBackupRestored
                false -> autoBackupSaved
                null -> autoBackupFailed
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val ok = runCatching {
                val content = accountFacade.exportBackupJson()
                withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri)) { "Backup output stream unavailable" }
                        .use { it.write(content.toByteArray()) }
                }
            }.isSuccess
            Toast.makeText(context, if (ok) exported else failed, Toast.LENGTH_SHORT).show()
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val ok = runCatching {
                val content = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }
                accountFacade.restoreBackupJson(checkNotNull(content))
            }.isSuccess
            Toast.makeText(context, if (ok) restored else failed, Toast.LENGTH_SHORT).show()
        }
    }

    SettingsScaffold(stringResource(R.string.settings_category_backup_title), navController) {
        SettingsSection(title = stringResource(R.string.settings_category_backup_title)) {
            ActionSettingsItem(
                title = stringResource(R.string.settings_export_backup_title),
                subtitle = stringResource(R.string.backup_export_subtitle),
                icon = { Icon(LyraIcons.Share, null, tint = colors.secondaryText) },
                primaryActionLabel = stringResource(R.string.backup_export_action),
                onPrimaryAction = { exportLauncher.launch("lyra-backup.json") },
            )
            ActionSettingsItem(
                title = stringResource(R.string.settings_import_backup_title),
                subtitle = stringResource(R.string.backup_import_subtitle),
                icon = { Icon(LyraIcons.Refresh, null, tint = colors.secondaryText) },
                primaryActionLabel = stringResource(R.string.backup_import_action),
                onPrimaryAction = { importLauncher.launch(arrayOf("application/json")) },
            )
        }

        SettingsSection(title = stringResource(R.string.history_auto_backup_section)) {
            val hasFolder = autoBackupFolderUri != null
            ActionSettingsItem(
                title = stringResource(R.string.history_auto_backup_title),
                subtitle = if (hasFolder) {
                    stringResource(R.string.history_auto_backup_on_subtitle, autoBackupFolderLabel.ifBlank { "LYRA" })
                } else {
                    stringResource(R.string.history_auto_backup_off_subtitle)
                },
                icon = { Icon(LyraIcons.History, null, tint = colors.secondaryText) },
                primaryActionLabel = stringResource(
                    if (hasFolder) R.string.history_auto_backup_change else R.string.history_auto_backup_choose,
                ),
                onPrimaryAction = { historyFolderPicker.launch(autoBackupFolderUri) },
                secondaryActionLabel = if (hasFolder) stringResource(R.string.history_auto_backup_restore) else null,
                onSecondaryAction = if (hasFolder) {
                    {
                        scope.launch {
                            val result = runCatching { accountFacade.restoreHistoryFromBackupFolder() }
                            val msg = when {
                                result.isFailure -> autoBackupFailed
                                result.getOrNull() == null -> autoBackupMissing
                                result.getOrNull() == true -> autoBackupRestored
                                else -> autoBackupUpToDate
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    null
                },
            )
            if (hasFolder) {
                SettingsItem(
                    title = stringResource(R.string.history_auto_backup_turn_off),
                    subtitle = "",
                    leadingIcon = { Icon(LyraIcons.Close, null, tint = colors.secondaryText) },
                    onClick = { accountFacade.clearHistoryBackupFolder() },
                )
            }
        }

        SettingsSection(title = stringResource(R.string.lyra_backup_reset_section)) {
            SettingsRow(
                title = stringResource(R.string.lyra_backup_reset_title),
                subtitle = stringResource(R.string.lyra_backup_reset_subtitle),
                leadingIcon = { Icon(LyraIcons.Refresh, null, tint = colors.secondaryText) },
            )
            SettingsDestructiveRow(stringResource(R.string.lyra_backup_reset_title)) {
                confirmReset = true
            }
        }
    }

    if (confirmReset) {
        SettingsConfirmDialog(
            title = stringResource(R.string.lyra_backup_reset_confirm_title),
            text = stringResource(R.string.lyra_backup_reset_confirm_body),
            confirm = stringResource(R.string.lyra_backup_reset_title),
            onConfirm = {
                accountFacade.resetSettingsToDefaults()
                AppLocales.apply(context, AppSettings.LANGUAGE_SYSTEM)
                Toast.makeText(context, resetDone, Toast.LENGTH_SHORT).show()
            },
            onDismiss = { confirmReset = false },
        )
    }
}
