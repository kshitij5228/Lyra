package app.lyra.music.ui.screens.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import app.lyra.music.R
import app.lyra.music.data.addons.AddonConfig
import app.lyra.music.data.addons.AddonException
import app.lyra.music.data.addons.AddonProblem
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraDialog
import app.lyra.music.ui.components.LyraSwitch
import app.lyra.music.ui.state.LyraAccountAndSettingsActions
import app.lyra.music.ui.state.LyraModelAccountAndSettingsFacade
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Add-ons: other people's catalogues LYRA can search and play from, in the
 * listener's order of preference, and whether queued tracks prefer them.
 */
@Composable
internal fun AddonsSettings(accountFacade: LyraModelAccountAndSettingsFacade, navController: NavHostController) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val addons by accountFacade.addonsFlow().collectAsStateWithLifecycle()
    val settings by accountFacade.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var managing by remember { mutableStateOf<String?>(null) }
    var pickingQuality by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<AddonConfig?>(null) }
    /** What the last check of each add-on found, until the page is left. */
    val checks = remember { mutableStateMapOf<String, String>() }
    val anyEnabled = addons.any { it.enabled }

    fun check(config: AddonConfig) {
        checks[config.id] = resources.getString(R.string.addons_checking)
        scope.launch {
            val result = withContext(Dispatchers.IO) { accountFacade.identifyAddon(config.url) }
            result.onSuccess { accountFacade.refreshAddon(config.id, it) }
            checks[config.id] = result.fold(
                { resources.getString(R.string.addons_check_ok) },
                { resources.getString(addonProblemText(it)) },
            )
        }
    }

    SettingsScaffold(stringResource(R.string.settings_addons_title), navController) {
        SettingsSection(title = null, footer = stringResource(R.string.addons_direct_stream_footer)) {
            SwitchSettingItem(
                title = stringResource(R.string.addons_direct_stream),
                subtitle = if (anyEnabled) stringResource(R.string.addons_direct_stream_subtitle)
                    else stringResource(R.string.addons_add_one_first),
                checked = settings.directSourceStream && anyEnabled,
                onCheckedChange = { on -> accountFacade.updateSettings { it.copy(directSourceStream = on) } },
                leadingIcon = { Icon(LyraIcons.HighQuality, null, tint = LyraTheme.colors.primaryText) },
                enabled = anyEnabled,
            )
            SwitchSettingItem(
                title = stringResource(R.string.addons_lossless_upgrade),
                subtitle = if (anyEnabled) stringResource(R.string.addons_lossless_upgrade_subtitle)
                    else stringResource(R.string.addons_add_one_first),
                checked = settings.losslessUpgrade && anyEnabled,
                onCheckedChange = { on -> accountFacade.updateSettings { it.copy(losslessUpgrade = on) } },
                leadingIcon = { Icon(LyraIcons.Waveform, null, tint = LyraTheme.colors.primaryText) },
                enabled = anyEnabled,
            )
            if ((settings.directSourceStream || settings.losslessUpgrade) && anyEnabled) {
                SliderSettingsItem(
                    label = stringResource(R.string.addons_tolerance),
                    value = settings.addonLengthToleranceSec.toFloat(),
                    valueRange = 1f..15f,
                    steps = 13,
                    onValueChange = { v -> accountFacade.updateSettings { it.copy(addonLengthToleranceSec = v.toInt().coerceIn(1, 15)) } },
                    valueText = { resources.getString(R.string.addons_tolerance_value, it.toInt()) },
                )
            }
        }

        SettingsSection(title = stringResource(R.string.addons_section), footer = stringResource(R.string.addons_footer)) {
            addons.forEach { config ->
                val quality = config.qualityOptions.firstOrNull { it.value == config.pickedQuality }?.label
                    ?: config.qualityOptions.firstOrNull()?.label
                val subtitle = checks[config.id] ?: listOfNotNull(
                    config.version.ifBlank { null }?.let { stringResource(R.string.addons_version, it) },
                    quality,
                    if (config.needsLosslessOutput) stringResource(R.string.addons_needs_lossless_output) else null,
                ).joinToString(" · ")
                LyraCard(modifier = Modifier.fillMaxWidth(), onClick = { managing = config.id }) {
                    SettingsRow(
                        title = config.name,
                        subtitle = subtitle,
                        leadingIcon = { Icon(LyraIcons.Link, null, tint = LyraTheme.colors.primaryText) },
                    ) {
                        LyraSwitch(
                            checked = config.enabled,
                            onCheckedChange = { on ->
                                accountFacade.setAddonEnabled(config.id, on)
                                if (!on && !accountFacade.anyAddonEnabled()) {
                                    accountFacade.updateSettings { it.copy(directSourceStream = false) }
                                }
                            },
                        )
                    }
                }
            }
            SettingsItem(
                title = stringResource(R.string.addons_add),
                subtitle = stringResource(R.string.addons_add_subtitle),
                leadingIcon = { Icon(LyraIcons.Add, null, tint = LyraTheme.colors.interactiveAccent) },
                onClick = { adding = true },
            )
        }
    }

    if (adding) AddAddonDialog(accountFacade, onDismiss = { adding = false }, onAdded = { config ->
        adding = false
        Toast.makeText(context, resources.getString(R.string.addons_added, config.name), Toast.LENGTH_SHORT).show()
    })

    val managed = addons.firstOrNull { it.id == managing }
    if (managed != null) {
        val index = addons.indexOf(managed)
        val actions = linkedMapOf<String, String>().apply {
            if (managed.qualityOptions.isNotEmpty()) put("quality", stringResource(R.string.addons_quality))
            put("check", stringResource(R.string.addons_check))
            if (index > 0) put("up", stringResource(R.string.addons_move_up))
            if (index < addons.lastIndex) put("down", stringResource(R.string.addons_move_down))
            put("remove", stringResource(R.string.addons_remove))
        }
        val currentQuality = managed.qualityOptions.firstOrNull { it.value == managed.pickedQuality }
            ?: managed.qualityOptions.firstOrNull()
        SettingsOptionsSheet(
            title = managed.name,
            options = actions,
            selectedKey = "",
            details = buildMap { currentQuality?.let { put("quality", it.label) } },
            onSelect = { key ->
                managing = null
                when (key) {
                    "quality" -> pickingQuality = managed.id
                    "check" -> check(managed)
                    "up" -> accountFacade.moveAddon(managed.id, -1)
                    "down" -> accountFacade.moveAddon(managed.id, 1)
                    "remove" -> removing = managed
                }
            },
            onDismiss = { managing = null },
        )
    }

    val picking = addons.firstOrNull { it.id == pickingQuality }
    if (picking != null) {
        SettingsOptionsSheet(
            title = stringResource(R.string.addons_quality),
            options = picking.qualityOptions.associate { it.value to it.label },
            selectedKey = picking.pickedQuality ?: picking.qualityOptions.firstOrNull()?.value.orEmpty(),
            note = stringResource(R.string.addons_quality_note),
            onSelect = { value -> accountFacade.setAddonQuality(picking.id, value); pickingQuality = null },
            onDismiss = { pickingQuality = null },
        )
    }

    removing?.let { config ->
        SettingsConfirmDialog(
            title = stringResource(R.string.addons_remove_title, config.name),
            text = stringResource(R.string.addons_remove_message),
            confirm = stringResource(R.string.addons_remove),
            onConfirm = {
                accountFacade.removeAddon(config.id)
                if (!accountFacade.anyAddonEnabled()) accountFacade.updateSettings { it.copy(directSourceStream = false) }
            },
            onDismiss = { removing = null },
        )
    }
}

/** Paste an address; the add-on is asked what it is before it joins the list. */
@Composable
private fun AddAddonDialog(accountFacade: LyraAccountAndSettingsActions, onDismiss: () -> Unit, onAdded: (AddonConfig) -> Unit) {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit() {
        val entered = url.trim()
        if (entered.isEmpty() || working) return
        if (accountFacade.hasAddonUrl(entered)) { error = resources.getString(R.string.addons_duplicate); return }
        working = true
        error = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { accountFacade.identifyAddon(entered) }
            working = false
            result.onSuccess { manifest -> onAdded(accountFacade.addAddon(entered, manifest)) }
                .onFailure { error = resources.getString(addonProblemText(it)) }
        }
    }

    LyraDialog(
        title = stringResource(R.string.addons_add),
        confirmLabel = stringResource(R.string.addons_add_confirm),
        onConfirm = ::submit,
        dismissLabel = stringResource(R.string.common_cancel),
        onDismissRequest = onDismiss,
        confirmEnabled = url.isNotBlank() && !working,
        confirmLoading = working,
        body = stringResource(R.string.addons_add_message),
        extraContent = {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it; error = null },
                placeholder = { Text(stringResource(R.string.addons_add_placeholder)) },
                singleLine = true,
                enabled = !working,
                isError = error != null,
                supportingText = error?.let { { Text(it) } },
                shape = LyraShapes.Control,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
        },
    )
}

private fun addonProblemText(failure: Throwable): Int = when ((failure as? AddonException)?.problem) {
    AddonProblem.NotAnAddon -> R.string.addon_problem_not_an_addon
    AddonProblem.NoSearch -> R.string.addon_problem_no_search
    AddonProblem.NoManifest -> R.string.addon_problem_no_manifest
    AddonProblem.BadAddress -> R.string.addon_problem_bad_address
    AddonProblem.EmptyAnswer -> R.string.addon_problem_empty
    AddonProblem.NeedsAttestation -> R.string.addon_problem_attestation
    AddonProblem.Refused -> R.string.addon_problem_refused
    null -> R.string.addon_problem_unreachable
}
