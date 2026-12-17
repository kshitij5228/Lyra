package app.lyra.music.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.lyra.music.R
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraTheme
import androidx.compose.ui.res.stringResource

/** Shared solid LYRA chrome for pushed utility and detail destinations. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyraPageScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val isMidnight = LyraTheme.isMidnight

    Scaffold(
        modifier = modifier,
        containerColor = if (isMidnight) Color.Transparent else colors.canvas,
        contentColor = colors.primaryText,
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = title,
                        style = typography.headlineSection,
                        color = colors.primaryText,
                        maxLines = 1,
                    )
                },
                navigationIcon = {
                    LyraIconButton(
                        icon = LyraIcons.Back,
                        contentDescription = stringResource(R.string.common_back),
                        onClick = onBack,
                        contentColor = colors.primaryText,
                    )
                },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = if (isMidnight) Color.Transparent else colors.canvas,
                    scrolledContainerColor = if (isMidnight) colors.canvas.copy(alpha = 0.88f) else colors.canvas,
                    navigationIconContentColor = colors.primaryText,
                    titleContentColor = colors.primaryText,
                    actionIconContentColor = colors.primaryText,
                ),
            )
        },
        content = content,
    )
}
