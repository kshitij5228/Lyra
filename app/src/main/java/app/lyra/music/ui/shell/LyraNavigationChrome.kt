package app.lyra.music.ui.shell

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lyra.music.ui.components.LyraDivider
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.navigation.LyraTab
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.ui.theme.LyraWindowClass

/**
 * Compact anchored bottom navigation bar for LYRA (`4` destinations: Listen, Discover, Search, Shelf).
 *
 * Completely replaces LYRA's floating glass capsule with a grounded architectural surface
 * carrying clear `48dp+` targets, filled-vs-outline icon hierarchy, and visible text labels.
 */
@Composable
fun LyraBottomNavBar(
    currentTab: LyraTab?,
    onSelectTab: (LyraTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val haptics = LocalHapticFeedback.current
    val navBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surfaceLow),
    ) {
        LyraDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = spacing.bottomNavHeight)
                .padding(bottom = navBottomInset)
                .padding(horizontal = spacing.space1, vertical = 4.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LyraTab.entries.forEach { tab ->
                val selected = currentTab == tab
                val label = stringResource(tab.labelResId)
                val iconTint = if (selected) colors.highlight else colors.secondaryText
                val textTint = if (selected) colors.highlight else colors.secondaryText

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(LyraShapes.Control)
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectTab(tab)
                            },
                        )
                        .padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (selected) tab.filledIcon else tab.outlinedIcon,
                            contentDescription = label,
                            tint = iconTint,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = label,
                        style = typography.studioLabel,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = textTint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Adaptive start-edge navigation rail for Medium / Expanded windows (`>= 600dp`: foldables & tablets).
 * Uses compact rail width on Medium screens and labeled items across all 4 studio tabs.
 */
@Composable
fun LyraNavRail(
    currentTab: LyraTab?,
    onSelectTab: (LyraTab) -> Unit,
    windowClass: LyraWindowClass,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val haptics = LocalHapticFeedback.current
    val expandedRail = windowClass == LyraWindowClass.EXPANDED

    Row(modifier = modifier.fillMaxHeight()) {
        if (!expandedRail) {
            NavigationRail(
                containerColor = colors.surfaceLow,
                contentColor = colors.primaryText,
                modifier = Modifier
                    .width(spacing.railWidthCompact)
                    .fillMaxHeight(),
                header = {
                    Box(
                        modifier = Modifier
                            .statusBarsPadding()
                            .padding(vertical = spacing.space4),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painter = painterResource(LyraIcons.BrandMarkRes),
                            contentDescription = "LYRA",
                            colorFilter = ColorFilter.tint(colors.interactiveAccent),
                            modifier = Modifier.size(26.dp),
                        )
                    }
                },
            ) {
                Spacer(Modifier.height(spacing.space2))
                LyraTab.entries.forEach { tab ->
                    val selected = currentTab == tab
                    val label = stringResource(tab.labelResId)
                    NavigationRailItem(
                        selected = selected,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectTab(tab)
                        },
                        icon = {
                            Icon(
                                imageVector = if (selected) tab.filledIcon else tab.outlinedIcon,
                                contentDescription = label,
                                modifier = Modifier.size(22.dp),
                            )
                        },
                        label = {
                            Text(
                                text = label,
                                style = typography.studioLabel,
                                maxLines = 1,
                            )
                        },
                        colors = NavigationRailItemDefaults.colors(
                            selectedIconColor = colors.highlight,
                            selectedTextColor = colors.highlight,
                            indicatorColor = colors.tonalAccentContainer,
                            unselectedIconColor = colors.secondaryText,
                            unselectedTextColor = colors.secondaryText,
                        ),
                    )
                }
            }
        } else {
            // Wide studio rail (`220dp`) on tablets >= 840dp
            Column(
                modifier = Modifier
                    .width(spacing.railWidthExpanded)
                    .fillMaxHeight()
                    .background(colors.surfaceLow)
                    .statusBarsPadding()
                    .padding(horizontal = spacing.space3, vertical = spacing.space4)
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(spacing.space2),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = spacing.space2, vertical = spacing.space2),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    Image(
                        painter = painterResource(LyraIcons.BrandMarkRes),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(colors.interactiveAccent),
                        modifier = Modifier.size(24.dp),
                    )
                    Text(
                        text = "LYRA",
                        style = typography.headlineSection,
                        fontWeight = FontWeight.Bold,
                        color = colors.primaryText,
                    )
                }
                Spacer(Modifier.height(spacing.space2))
                LyraTab.entries.forEach { tab ->
                    val selected = currentTab == tab
                    val label = stringResource(tab.labelResId)
                    val bg = if (selected) colors.tonalAccentContainer else Color.Transparent
                    val fg = if (selected) colors.highlight else colors.secondaryText

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .clip(LyraShapes.Control)
                            .background(bg)
                            .clickable(role = Role.Tab) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectTab(tab)
                            }
                            .padding(horizontal = spacing.space3),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                    ) {
                        Icon(
                            imageVector = if (selected) tab.filledIcon else tab.outlinedIcon,
                            contentDescription = null,
                            tint = fg,
                            modifier = Modifier.size(22.dp),
                        )
                        Text(
                            text = label,
                            style = typography.titleCompact,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .width(spacing.hairline)
                .fillMaxHeight()
                .background(colors.hairline),
        )
    }
}
