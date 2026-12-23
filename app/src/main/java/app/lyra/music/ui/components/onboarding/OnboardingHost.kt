package app.lyra.music.ui.components.onboarding

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lyra.music.R
import app.lyra.music.data.Onboarding
import app.lyra.music.data.OnboardingStep
import app.lyra.music.data.preferences.SettingsStore
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraThemeSelectorGroup
import app.lyra.music.ui.components.lyraThemeNameRes
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraMotion
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import app.lyra.music.ui.theme.LyraThemePreset
import app.lyra.music.ui.theme.resolveLyraThemePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Full-bleed LYRA first-launch Welcome studio experience & guided tour overlay.
 *
 * Welcome presents the official LYRA mark + wordmark, tagline ("Listen Your Rhythm Anywhere"),
 * and an immediate live theme picker for Graphite, Auric, and Obsidian Bronze with zero glass popup
 * chrome or obsolete App Style switches. Tour steps sync the underlying primary tab behind a calm
 * scrim so each capability stays visible as the user steps through or skips.
 */
@Composable
fun OnboardingHost(
    onSelectTab: (String) -> Unit,
    onActiveChange: (Boolean) -> Unit = {},
    onReplayStarted: () -> Unit = {},
) {
    val context = LocalContext.current
    var step by rememberSaveable { mutableStateOf<OnboardingStep?>(null) }

    LaunchedEffect(Unit) {
        val due = withContext(Dispatchers.IO) { Onboarding.shouldShow(context) }
        if (due && step == null) {
            onActiveChange(true)
            step = OnboardingStep.WELCOME
        } else if (step == null) {
            onActiveChange(false)
        }
    }
    LaunchedEffect(Unit) {
        Onboarding.replayRequests.collect {
            onReplayStarted()
            onActiveChange(true)
            step = OnboardingStep.WELCOME
        }
    }
    LaunchedEffect(step) {
        step?.tabRoute?.let(onSelectTab)
    }

    val current = step ?: return

    fun completeOnboarding() {
        step = null
        Onboarding.markSeen(context)
        onActiveChange(false)
    }

    BackHandler(enabled = true) {
        if (current == OnboardingStep.WELCOME) {
            completeOnboarding()
        } else {
            step = current.previous()
        }
    }

    val enterSpec = LyraMotion.fast<Float>()
    val exitSpec = LyraMotion.exitStandard<Float>()

    AnimatedContent(
        targetState = current == OnboardingStep.WELCOME,
        transitionSpec = { fadeIn(enterSpec) togetherWith fadeOut(exitSpec) },
        label = "lyraOnboardingSurface",
    ) { showWelcome ->
        if (showWelcome) {
            LyraWelcomeScreen(
                onTakeTour = { step = OnboardingStep.LISTEN },
                onSkipTour = ::completeOnboarding,
            )
        } else {
            LyraTourOverlay(
                step = current,
                onPrevious = { step = current.previous() },
                onNext = {
                    val next = current.next()
                    if (next != null) step = next else completeOnboarding()
                },
                onFinishOrSkip = ::completeOnboarding,
            )
        }
    }
}

@Composable
private fun LyraWelcomeScreen(
    onTakeTour: () -> Unit,
    onSkipTour: () -> Unit,
) {
    val context = LocalContext.current
    val settingsStore = remember(context) { SettingsStore.get(context) }
    val settings by settingsStore.settings.collectAsStateWithLifecycle()
    val systemDark = isSystemInDarkTheme()
    val selectedPreset = remember(settings.themeMode, systemDark) {
        resolveLyraThemePreset(themeMode = settings.themeMode, isSystemDark = systemDark)
    }

    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {},
        color = colors.canvas,
        contentColor = colors.primaryText,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            val containerMinHeight = maxHeight
            Column(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = containerMinHeight)
                    .padding(horizontal = spacing.space5, vertical = spacing.space5),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.space4)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_lyra_preview),
                            contentDescription = stringResource(R.string.lyra_splash_name),
                            modifier = Modifier
                                .size(64.dp)
                                .clip(LyraShapes.LargeControl)
                                .border(spacing.hairline, colors.artworkHairline, LyraShapes.LargeControl),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = stringResource(R.string.lyra_splash_name),
                                style = typography.launchWordmark,
                                color = colors.primaryText,
                            )
                            Text(
                                text = stringResource(R.string.lyra_splash_tagline).uppercase(),
                                style = typography.studioLabel,
                                color = colors.highlight,
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(spacing.space2)) {
                        Text(
                            text = stringResource(R.string.onboarding_welcome_title),
                            style = typography.displayEditorial,
                            color = colors.primaryText,
                        )
                        Text(
                            text = stringResource(R.string.lyra_onboarding_welcome_intro),
                            style = typography.bodyPrimary,
                            color = colors.secondaryText,
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(spacing.space2)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.lyra_onboarding_theme_section),
                                style = typography.titleCompact,
                                color = colors.primaryText,
                            )
                            LyraBadge(
                                text = stringResource(lyraThemeNameRes(selectedPreset)),
                                tone = LyraBadgeTone.IrisTonal,
                            )
                        }
                        LyraThemeSelectorGroup(
                            selectedPreset = selectedPreset,
                            onSelectPreset = { preset ->
                                settingsStore.update { it.copy(themeMode = preset.storageKey) }
                            },
                            showHeader = false,
                        )
                        Text(
                            text = stringResource(R.string.onboarding_look_note),
                            style = typography.bodySecondary,
                            color = colors.secondaryText,
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = spacing.space5),
                    verticalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    LyraButton(
                        text = stringResource(R.string.onboarding_take_tour),
                        onClick = onTakeTour,
                        style = LyraButtonStyle.Primary,
                        size = LyraButtonSize.Large,
                        leadingIcon = LyraIcons.Forward,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LyraButton(
                        text = stringResource(R.string.onboarding_skip_tour),
                        onClick = onSkipTour,
                        style = LyraButtonStyle.Outlined,
                        size = LyraButtonSize.Large,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun LyraTourOverlay(
    step: OnboardingStep,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onFinishOrSkip: () -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.scrim.copy(alpha = 0.72f))
            .pointerInput(Unit) {}
            .navigationBarsPadding()
            .padding(horizontal = spacing.space4, vertical = spacing.space4),
        contentAlignment = Alignment.BottomCenter,
    ) {
        LyraCard(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth(),
            shape = LyraShapes.Dialog,
            containerColor = colors.surfaceLow,
            borderColor = colors.outlineStrong.copy(alpha = 0.5f),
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
                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(LyraShapes.Control)
                            .background(colors.tonalAccentContainer)
                            .border(spacing.hairline, colors.hairline, LyraShapes.Control),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = stepIcon(step),
                            contentDescription = null,
                            tint = colors.highlight,
                            modifier = Modifier.size(spacing.iconMedium),
                        )
                    }
                    LyraBadge(
                        text = stringResource(
                            R.string.onboarding_step_count,
                            step.tourIndex,
                            OnboardingStep.TOUR_COUNT,
                        ),
                        tone = LyraBadgeTone.IrisTonal,
                    )
                    Spacer(Modifier.weight(1f))
                    if (step != OnboardingStep.FINISH) {
                        LyraButton(
                            text = stringResource(R.string.onboarding_skip),
                            onClick = onFinishOrSkip,
                            style = LyraButtonStyle.Ghost,
                            size = LyraButtonSize.Compact,
                        )
                    }
                }

                // Step progress bars
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.space1),
                ) {
                    for (index in 1..OnboardingStep.TOUR_COUNT) {
                        val reached = index <= step.tourIndex
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(3.dp)
                                .clip(LyraShapes.MicroIndicator)
                                .background(
                                    if (reached) colors.interactiveAccent else colors.surfaceHighest,
                                ),
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(spacing.space1)) {
                    Text(
                        text = stringResource(stepTitleRes(step)),
                        style = typography.headlineSection,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.primaryText,
                    )
                    Text(
                        text = stringResource(stepBodyRes(step)),
                        style = typography.bodyPrimary,
                        color = colors.secondaryText,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    val prev = step.previous()
                    if (prev != null) {
                        LyraButton(
                            text = stringResource(R.string.lyra_onboarding_back),
                            onClick = onPrevious,
                            style = LyraButtonStyle.Outlined,
                            size = LyraButtonSize.Medium,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    val isLast = step == OnboardingStep.FINISH
                    LyraButton(
                        text = stringResource(
                            if (isLast) R.string.onboarding_finish else R.string.onboarding_next,
                        ),
                        onClick = onNext,
                        style = LyraButtonStyle.Primary,
                        size = LyraButtonSize.Medium,
                        leadingIcon = if (isLast) LyraIcons.Check else null,
                        modifier = Modifier.weight(if (prev != null) 1.4f else 1f),
                    )
                }
            }
        }
    }
}

private fun stepIcon(step: OnboardingStep): ImageVector = when (step) {
    OnboardingStep.WELCOME -> LyraIcons.MusicNote
    OnboardingStep.LISTEN -> LyraIcons.ListenFilled
    OnboardingStep.DISCOVER -> LyraIcons.DiscoverFilled
    OnboardingStep.SEARCH -> LyraIcons.Search
    OnboardingStep.JAM -> LyraIcons.JamFilled
    OnboardingStep.SHELF -> LyraIcons.ShelfFilled
    OnboardingStep.FINISH -> LyraIcons.CheckCircle
}

@StringRes
private fun stepTitleRes(step: OnboardingStep): Int = when (step) {
    OnboardingStep.WELCOME -> R.string.onboarding_welcome_title
    OnboardingStep.LISTEN -> R.string.lyra_onboarding_tour_step_listen_title
    OnboardingStep.DISCOVER -> R.string.lyra_onboarding_tour_step_discover_title
    OnboardingStep.SEARCH -> R.string.lyra_onboarding_tour_step_search_title
    OnboardingStep.JAM -> R.string.lyra_onboarding_tour_step_jam_title
    OnboardingStep.SHELF -> R.string.lyra_onboarding_tour_step_shelf_title
    OnboardingStep.FINISH -> R.string.onboarding_finish
}.let { res ->
    if (step == OnboardingStep.FINISH) R.string.lyra_onboarding_tour_step_settings_title else res
}

@StringRes
private fun stepBodyRes(step: OnboardingStep): Int = when (step) {
    OnboardingStep.WELCOME -> R.string.lyra_onboarding_welcome_intro
    OnboardingStep.LISTEN -> R.string.lyra_onboarding_tour_step_listen_body
    OnboardingStep.DISCOVER -> R.string.lyra_onboarding_tour_step_discover_body
    OnboardingStep.SEARCH -> R.string.lyra_onboarding_tour_step_search_body
    OnboardingStep.JAM -> R.string.lyra_onboarding_tour_step_jam_body
    OnboardingStep.SHELF -> R.string.lyra_onboarding_tour_step_shelf_body
    OnboardingStep.FINISH -> R.string.lyra_onboarding_tour_step_settings_body
}
