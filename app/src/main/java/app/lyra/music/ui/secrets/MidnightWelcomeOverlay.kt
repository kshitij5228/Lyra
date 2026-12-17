package app.lyra.music.ui.secrets

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lyra.music.R
import app.lyra.music.ui.utils.LocalAppHapticsConfig
import app.lyra.music.ui.utils.LocalReducedMotion
import app.lyra.music.ui.components.lyraPressFeedback
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraMotion
import app.lyra.music.ui.theme.LyraPalette
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import kotlinx.coroutines.delay

/**
 * Automatic midnight launch experience shown once per eligible launch (`12:00 AM .. 3:59 AM`).
 *
 * Transitions calmly from an opening animated night sky directly into the "Good Night." prompt and
 * activates the app-wide Midnight Theme on `Continue`.
 */
@Composable
fun MidnightWelcomeOverlay(
    onContinue: () -> Unit,
    onDismissWithoutMidnight: () -> Unit,
) {
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val reducedMotion = LocalReducedMotion.current
    val hapticsEnabled = LocalAppHapticsConfig.current.enabled
    val haptics = LocalHapticFeedback.current

    var step by remember(reducedMotion) {
        mutableIntStateOf(if (reducedMotion) 1 else 0)
    }

    LaunchedEffect(reducedMotion) {
        if (!reducedMotion && step == 0) {
            delay(1_150L)
            step = 1
        }
    }

    BackHandler(enabled = true, onBack = onDismissWithoutMidnight)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(LyraPalette.MidnightMainBackground),
    ) {
        NightSkyAtmosphere(
            isFullIntro = true,
            modifier = Modifier.fillMaxSize(),
        )

        AnimatedContent(
            targetState = step,
            transitionSpec = {
                val dur = if (reducedMotion) 0 else 480
                fadeIn(tween(dur, easing = LyraMotion.EnterEasing)) togetherWith
                    fadeOut(tween(dur / 2, easing = LyraMotion.ExitEasing))
            },
            label = "midnightWelcomeTransition",
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) { currentStep ->
            if (currentStep == 0) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = spacing.space6),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(spacing.space4),
                    ) {
                        Text(
                            text = stringResource(R.string.app_name).uppercase(),
                            style = typography.launchWordmark.copy(
                                letterSpacing = 8.sp,
                                fontWeight = FontWeight.Normal,
                            ),
                            color = LyraPalette.MidnightPrimaryText,
                            textAlign = TextAlign.Center,
                        )
                        MoonlightWaveformDivider(modifier = Modifier.widthIn(max = 180.dp).fillMaxWidth())
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = spacing.space6, vertical = spacing.space8),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Spacer(modifier = Modifier.height(spacing.space8))

                    Text(
                        text = stringResource(R.string.lyra_secret_midnight_welcome_title),
                        style = typography.displayEditorial.copy(
                            fontWeight = FontWeight.Medium,
                        ),
                        color = LyraPalette.MidnightPrimaryText,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { heading() },
                    )

                    Spacer(modifier = Modifier.height(spacing.space5))

                    Text(
                        text = stringResource(R.string.lyra_secret_midnight_welcome_body),
                        style = typography.bodyPrimary,
                        color = LyraPalette.MidnightSecondaryText,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(max = 300.dp),
                    )

                    Spacer(modifier = Modifier.height(spacing.space5))

                    MoonlightWaveformDivider(modifier = Modifier.widthIn(max = 180.dp).fillMaxWidth())

                    Spacer(modifier = Modifier.height(spacing.space8))

                    val continueInteraction = remember { MutableInteractionSource() }
                    Surface(
                        onClick = {
                            if (hapticsEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            onContinue()
                        },
                        shape = LyraShapes.Pill,
                        color = LyraPalette.MidnightPrimarySurface,
                        contentColor = LyraPalette.MidnightPrimaryText,
                        border = BorderStroke(
                            width = spacing.hairline,
                            color = LyraPalette.MidnightPrimaryAccent.copy(alpha = 0.55f),
                        ),
                        interactionSource = continueInteraction,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .heightIn(min = spacing.minTouchTarget)
                            .lyraPressFeedback(continueInteraction, enabled = !reducedMotion),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                            modifier = Modifier.padding(horizontal = spacing.space6, vertical = spacing.space3),
                        ) {
                            Text(
                                text = stringResource(R.string.lyra_secret_midnight_continue),
                                style = typography.actionLabel,
                                color = LyraPalette.MidnightPrimaryText,
                            )
                            Icon(
                                imageVector = LyraIcons.Forward,
                                contentDescription = null,
                                tint = LyraPalette.MidnightPrimaryAccent,
                                modifier = Modifier.size(spacing.iconSmall),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MoonlightWaveformDivider(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.height(16.dp)) {
        val midY = size.height / 2f
        val w = size.width
        val center = w / 2f
        val fadeWidth = w * 0.36f

        drawLine(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Transparent, LyraPalette.MidnightSecondaryAccent.copy(alpha = 0.55f)),
                startX = 0f,
                endX = fadeWidth,
            ),
            start = Offset(0f, midY),
            end = Offset(center - 16.dp.toPx(), midY),
            strokeWidth = 0.8.dp.toPx(),
        )
        drawLine(
            brush = Brush.horizontalGradient(
                colors = listOf(LyraPalette.MidnightSecondaryAccent.copy(alpha = 0.55f), Color.Transparent),
                startX = center + 16.dp.toPx(),
                endX = w,
            ),
            start = Offset(center + 16.dp.toPx(), midY),
            end = Offset(w, midY),
            strokeWidth = 0.8.dp.toPx(),
        )

        val bars = 7
        val barW = 1.6.dp.toPx()
        val step = 3.2.dp.toPx()
        val startX = center - ((bars - 1) * step) / 2f
        val ratios = floatArrayOf(0.28f, 0.52f, 0.80f, 1.0f, 0.80f, 0.52f, 0.28f)
        val corner = CornerRadius(barW / 2f, barW / 2f)
        for (i in 0 until bars) {
            val h = 11.dp.toPx() * ratios[i]
            drawRoundRect(
                color = LyraPalette.MidnightPrimaryAccent,
                topLeft = Offset(startX + i * step - barW / 2f, midY - h / 2f),
                size = Size(barW, h),
                cornerRadius = corner,
            )
        }
    }
}
