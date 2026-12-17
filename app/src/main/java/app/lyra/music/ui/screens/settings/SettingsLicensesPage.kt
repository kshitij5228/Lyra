package app.lyra.music.ui.screens.settings

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import app.lyra.music.R
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraModalSheet
import app.lyra.music.ui.theme.JetBrainsMonoStudio
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Packaged license and legal-notice documents embedded inside `assets/licenses/`.
 */
internal enum class LicenseDocument(
    val assetPath: String,
    val titleRes: Int,
    val subtitleRes: Int,
) {
    GPL_V3(
        assetPath = "licenses/LICENSE-GPL-3.0.txt",
        titleRes = R.string.lyra_licenses_gpl_full_title,
        subtitleRes = R.string.lyra_licenses_gpl_full_subtitle,
    ),
    OFL_PLUS_JAKARTA_SANS(
        assetPath = "licenses/OFL-PlusJakartaSans.txt",
        titleRes = R.string.lyra_licenses_font_pjs_title,
        subtitleRes = R.string.lyra_licenses_font_pjs_subtitle,
    ),
    OFL_NEWSREADER(
        assetPath = "licenses/OFL-Newsreader.txt",
        titleRes = R.string.lyra_licenses_font_newsreader_title,
        subtitleRes = R.string.lyra_licenses_font_newsreader_subtitle,
    ),
    OFL_JETBRAINS_MONO(
        assetPath = "licenses/OFL-JetBrainsMono.txt",
        titleRes = R.string.lyra_licenses_font_jbm_title,
        subtitleRes = R.string.lyra_licenses_font_jbm_subtitle,
    ),
    MIT_RESONA(
        assetPath = "licenses/MIT-Resona.txt",
        titleRes = R.string.lyra_licenses_mit_resona_title,
        subtitleRes = R.string.lyra_licenses_mit_resona_subtitle,
    ),
    MIT_YT_DLP_ANDROID(
        assetPath = "licenses/MIT-yt-dlp-android.txt",
        titleRes = R.string.lyra_licenses_mit_ytdlp_title,
        subtitleRes = R.string.lyra_licenses_mit_ytdlp_subtitle,
    ),
    THIRD_PARTY_NOTICES(
        assetPath = "licenses/THIRD_PARTY_NOTICES.txt",
        titleRes = R.string.lyra_licenses_all_notices_title,
        subtitleRes = R.string.lyra_licenses_all_notices_subtitle,
    ),
}

internal fun loadLicenseAssetText(context: Context, document: LicenseDocument): String =
    context.assets.open(document.assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LicensesSettings(navController: NavHostController) {
    val context = LocalContext.current
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    var selectedDocument by remember { mutableStateOf<LicenseDocument?>(null) }
    var documentText by remember { mutableStateOf<String?>(null) }
    var loadError by remember { mutableStateOf(false) }

    LaunchedEffect(selectedDocument) {
        val doc = selectedDocument
        if (doc == null) {
            documentText = null
            loadError = false
            return@LaunchedEffect
        }
        documentText = null
        loadError = false
        val loaded = withContext(Dispatchers.IO) {
            runCatching { loadLicenseAssetText(context, doc) }
        }
        documentText = loaded.getOrNull()
        loadError = loaded.isFailure
    }

    SettingsScaffold(stringResource(R.string.lyra_about_licenses_title), navController) {
        LyraCard(
            shape = LyraShapes.Card,
            containerColor = colors.surfaceLow,
            borderColor = colors.hairline,
            showHairline = true,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(spacing.space4),
                verticalArrangement = Arrangement.spacedBy(spacing.space2),
            ) {
                Text(
                    text = stringResource(R.string.lyra_licenses_notice_heading),
                    style = typography.titleCard,
                    color = colors.primaryText,
                )
                Text(
                    text = stringResource(R.string.lyra_licenses_copyright_notice),
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                )
                Text(
                    text = stringResource(R.string.lyra_licenses_warranty_notice),
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                )
                Text(
                    text = stringResource(R.string.lyra_licenses_convey_notice),
                    style = typography.bodySecondary,
                    color = colors.secondaryText,
                )
            }
        }

        SettingsSection(title = stringResource(R.string.lyra_licenses_section_gpl)) {
            SettingsItem(
                title = stringResource(LicenseDocument.GPL_V3.titleRes),
                subtitle = stringResource(LicenseDocument.GPL_V3.subtitleRes),
                leadingIcon = { Icon(LyraIcons.Info, null, tint = colors.interactiveAccent) },
                onClick = { selectedDocument = LicenseDocument.GPL_V3 },
                trailingIcon = { SettingsChevron() },
            )
        }

        SettingsSection(
            title = stringResource(R.string.lyra_licenses_section_fonts),
            footer = stringResource(R.string.lyra_licenses_fonts_footer),
        ) {
            listOf(
                LicenseDocument.OFL_PLUS_JAKARTA_SANS,
                LicenseDocument.OFL_NEWSREADER,
                LicenseDocument.OFL_JETBRAINS_MONO,
            ).forEach { doc ->
                SettingsItem(
                    title = stringResource(doc.titleRes),
                    subtitle = stringResource(doc.subtitleRes),
                    leadingIcon = { Icon(LyraIcons.Info, null, tint = colors.secondaryText) },
                    onClick = { selectedDocument = doc },
                    trailingIcon = { SettingsChevron() },
                )
            }
        }

        SettingsSection(
            title = stringResource(R.string.lyra_licenses_section_third_party),
            footer = stringResource(R.string.lyra_licenses_third_party_footer),
        ) {
            listOf(
                LicenseDocument.MIT_RESONA,
                LicenseDocument.MIT_YT_DLP_ANDROID,
                LicenseDocument.THIRD_PARTY_NOTICES,
            ).forEach { doc ->
                SettingsItem(
                    title = stringResource(doc.titleRes),
                    subtitle = stringResource(doc.subtitleRes),
                    leadingIcon = { Icon(LyraIcons.Info, null, tint = colors.secondaryText) },
                    onClick = { selectedDocument = doc },
                    trailingIcon = { SettingsChevron() },
                )
            }
        }
    }

    val activeDoc = selectedDocument
    if (activeDoc != null) {
        LyraModalSheet(
            onDismissRequest = { selectedDocument = null },
            title = stringResource(activeDoc.titleRes),
            subtitle = stringResource(activeDoc.subtitleRes),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.pageGutter, vertical = spacing.space3),
                verticalArrangement = Arrangement.spacedBy(spacing.space3),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    val displayed = when {
                        loadError -> stringResource(R.string.lyra_licenses_load_error)
                        documentText != null -> documentText.orEmpty()
                        else -> stringResource(R.string.diagnostics_loading)
                    }
                    SelectionContainer {
                        Text(
                            text = displayed,
                            style = typography.bodySecondary.copy(fontFamily = JetBrainsMonoStudio),
                            color = if (loadError) colors.error else colors.primaryText,
                        )
                    }
                }
                LyraButton(
                    text = stringResource(R.string.lyra_licenses_close_action),
                    onClick = { selectedDocument = null },
                    modifier = Modifier.fillMaxWidth(),
                    size = LyraButtonSize.Medium,
                    style = LyraButtonStyle.Tonal,
                )
            }
        }
    }
}
