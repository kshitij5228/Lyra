package app.lyra.music.ui.components

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.lyra.music.R
import app.lyra.music.ui.theme.LyraIcons

@Composable
fun PrivacyPolicyLink() {
    var showSummary by remember { mutableStateOf(false) }
    TextButton(onClick = { showSummary = true }) {
        Text(stringResource(R.string.privacy_policy_link))
    }
    if (showSummary) {
        LyraDialog(
            title = stringResource(R.string.privacy_policy_link),
            body = stringResource(R.string.lyra_privacy_zero_telemetry_subtitle),
            confirmLabel = stringResource(R.string.common_ok),
            dismissLabel = null,
            icon = LyraIcons.Lock,
            onConfirm = { showSummary = false },
            onDismissRequest = { showSummary = false },
        )
    }
}
