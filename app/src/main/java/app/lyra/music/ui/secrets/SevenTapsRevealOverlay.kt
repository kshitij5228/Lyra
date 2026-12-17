package app.lyra.music.ui.secrets

import android.view.Window
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import app.lyra.music.R
import app.lyra.music.ui.utils.LocalAppHapticsConfig
import app.lyra.music.ui.utils.LocalReducedMotion
import app.lyra.music.ui.components.lyraPressFeedback
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraMotion
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

private object SevenTapsCosmicPalette {
    val ObsidianVoid = Color(0xFF08090F)
    val BronzeHalo = Color(0xFF281D13)
    val WarmBronze = Color(0xFFE0B982)
    val WarmBronzeMuted = Color(0xFFA87845)
    val ConstellationStarBright = Color(0xFFF3DEC0)
    val PrimaryInk = Color(0xFFF5F0E8)
    val SignatureInk = Color(0xFFE0B982)
    val ActionSurface = Color(0xFF181411)
}

private data class ConstellationNode(
    val angleDegrees: Float,
    val radiusFraction: Float,
    val radiusDp: Dp,
    val emphasized: Boolean,
)

private val SevenConstellationNodes = listOf(
    ConstellationNode(angleDegrees = -132f, radiusFraction = 0.86f, radiusDp = 2.4.dp, emphasized = true),
    ConstellationNode(angleDegrees = -84f, radiusFraction = 0.78f, radiusDp = 1.6.dp, emphasized = false),
    ConstellationNode(angleDegrees = -34f, radiusFraction = 0.90f, radiusDp = 2.6.dp, emphasized = true),
    ConstellationNode(angleDegrees = 18f, radiusFraction = 0.75f, radiusDp = 1.8.dp, emphasized = false),
    ConstellationNode(angleDegrees = 68f, radiusFraction = 0.88f, radiusDp = 2.2.dp, emphasized = true),
    ConstellationNode(angleDegrees = 124f, radiusFraction = 0.80f, radiusDp = 1.7.dp, emphasized = false),
    ConstellationNode(angleDegrees = 174f, radiusFraction = 0.91f, radiusDp = 2.3.dp, emphasized = true),
)

/**
 * Full-screen cosmic reveal experience for the Seven Taps Easter Egg.
 *
 * Uses a standalone full-screen [Dialog] so active playback, queue state, and back-stack entries
 * remain completely undisturbed.
 */
@Composable
fun SevenTapsRevealOverlay(
    onDismiss: () -> Unit,
    onExplore: () -> Unit = onDismiss,
) {
    val reducedMotion = LocalReducedMotion.current
    val hapticsEnabled = LocalAppHapticsConfig.current.enabled
    val haptics = LocalHapticFeedback.current
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        ConfigureCosmicDialogWindow(dialogWindow)

        BackHandler(enabled = true, onBack = onDismiss)

        val backdropAlpha = remember(reducedMotion) {
            Animatable(if (reducedMotion) 1f else 0f)
        }
        val emblemScale = remember(reducedMotion) {
            Animatable(if (reducedMotion) 1f else 0.92f)
        }
        val constellationTrace = remember(reducedMotion) {
            Animatable(if (reducedMotion) 1f else 0f)
        }
        var revealStage by remember(reducedMotion) {
            mutableIntStateOf(if (reducedMotion) 5 else 0)
        }

        LaunchedEffect(reducedMotion) {
            if (reducedMotion) {
                backdropAlpha.snapTo(1f)
                emblemScale.snapTo(1f)
                constellationTrace.snapTo(1f)
                revealStage = 5
                return@LaunchedEffect
            }
            backdropAlpha.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 360, easing = LyraMotion.EnterEasing),
            )
            emblemScale.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 460, easing = FastOutSlowInEasing),
            )
            constellationTrace.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 820, easing = FastOutSlowInEasing),
            )
            revealStage = 1
            delay(280L)
            revealStage = 2
            delay(320L)
            revealStage = 3
            delay(340L)
            revealStage = 4
            delay(260L)
            revealStage = 5
        }

        val ambientDriftDegrees by if (reducedMotion) {
            remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
        } else {
            val infiniteTransition = rememberInfiniteTransition(label = "sevenTapsOrbit")
            infiniteTransition.animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 72_000, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "sevenTapsOrbitAngle",
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .alpha(backdropAlpha.value)
                .background(SevenTapsCosmicPalette.ObsidianVoid),
        ) {
            // Subtle warm bronze cosmic glow centered quietly around the upper emblem
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                SevenTapsCosmicPalette.BronzeHalo.copy(alpha = 0.52f),
                                SevenTapsCosmicPalette.ObsidianVoid.copy(alpha = 0.92f),
                                SevenTapsCosmicPalette.ObsidianVoid,
                            ),
                            radius = 960f,
                        ),
                    ),
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = spacing.space6, vertical = spacing.space6),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(216.dp)
                        .graphicsLayer {
                            scaleX = emblemScale.value
                            scaleY = emblemScale.value
                        },
                ) {
                    ConstellationCanvas(
                        traceProgress = constellationTrace.value,
                        driftDegrees = ambientDriftDegrees,
                        modifier = Modifier.fillMaxSize(),
                    )

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(SevenTapsCosmicPalette.ObsidianVoid.copy(alpha = 0.92f))
                            .border(
                                width = spacing.hairline,
                                color = SevenTapsCosmicPalette.WarmBronzeMuted.copy(alpha = 0.55f),
                                shape = CircleShape,
                            ),
                    ) {
                        Icon(
                            painter = painterResource(LyraIcons.BrandMarkRes),
                            contentDescription = stringResource(R.string.lyra_secret_seven_taps_cd_emblem),
                            tint = SevenTapsCosmicPalette.WarmBronze,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(spacing.space4))

                ProgressiveCosmicBlock(visible = revealStage >= 1, reducedMotion = reducedMotion) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.widthIn(max = 360.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.lyra_secret_seven_taps_kicker),
                            style = typography.studioLabel,
                            color = SevenTapsCosmicPalette.WarmBronze,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.semantics { heading() },
                        )
                        Spacer(modifier = Modifier.height(spacing.space5))
                        Text(
                            text = stringResource(R.string.lyra_secret_seven_taps_stanza_1),
                            style = typography.displayEditorialQuote,
                            color = SevenTapsCosmicPalette.PrimaryInk,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(spacing.space5))

                ProgressiveCosmicBlock(visible = revealStage >= 2, reducedMotion = reducedMotion) {
                    Text(
                        text = stringResource(R.string.lyra_secret_seven_taps_stanza_2),
                        style = typography.bodyPrimary.copy(fontWeight = FontWeight.Medium),
                        color = SevenTapsCosmicPalette.PrimaryInk.copy(alpha = 0.90f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(max = 340.dp),
                    )
                }

                Spacer(modifier = Modifier.height(spacing.space5))

                ProgressiveCosmicBlock(visible = revealStage >= 3, reducedMotion = reducedMotion) {
                    Text(
                        text = stringResource(R.string.lyra_secret_seven_taps_stanza_3),
                        style = typography.bodyPrimary,
                        color = SevenTapsCosmicPalette.PrimaryInk.copy(alpha = 0.88f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(max = 340.dp),
                    )
                }

                Spacer(modifier = Modifier.height(spacing.space6))

                ProgressiveCosmicBlock(visible = revealStage >= 4, reducedMotion = reducedMotion) {
                    Text(
                        text = stringResource(R.string.lyra_secret_seven_taps_signature),
                        style = typography.titleCard.copy(fontWeight = FontWeight.Medium),
                        color = SevenTapsCosmicPalette.SignatureInk,
                        textAlign = TextAlign.Center,
                    )
                }

                Spacer(modifier = Modifier.height(spacing.space8))

                ProgressiveCosmicBlock(visible = revealStage >= 5, reducedMotion = reducedMotion) {
                    val interactionSource = remember { MutableInteractionSource() }
                    Surface(
                        onClick = {
                            if (hapticsEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            onExplore()
                        },
                        shape = LyraShapes.Pill,
                        color = SevenTapsCosmicPalette.ActionSurface,
                        contentColor = SevenTapsCosmicPalette.WarmBronze,
                        border = BorderStroke(
                            width = spacing.hairline,
                            color = SevenTapsCosmicPalette.WarmBronzeMuted.copy(alpha = 0.56f),
                        ),
                        interactionSource = interactionSource,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .heightIn(min = spacing.minTouchTarget)
                            .lyraPressFeedback(interactionSource, enabled = true),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(
                                horizontal = spacing.space6,
                                vertical = spacing.space3,
                            ),
                        ) {
                            Text(
                                text = stringResource(R.string.lyra_secret_seven_taps_action),
                                style = typography.actionLabel,
                                color = SevenTapsCosmicPalette.WarmBronze,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfigureCosmicDialogWindow(window: Window?) {
    SideEffect {
        if (window == null) return@SideEffect
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        window.setDimAmount(0f)
    }
}

@Composable
private fun ProgressiveCosmicBlock(
    visible: Boolean,
    reducedMotion: Boolean,
    content: @Composable () -> Unit,
) {
    if (reducedMotion) {
        if (visible) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                content()
            }
        }
        return
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(durationMillis = 360, easing = LyraMotion.EnterEasing)) +
            slideInVertically(
                animationSpec = tween(durationMillis = 360, easing = LyraMotion.EnterEasing),
                initialOffsetY = { fullHeight -> (fullHeight / 5).coerceAtLeast(8) },
            ),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

@Composable
private fun ConstellationCanvas(
    traceProgress: Float,
    driftDegrees: Float,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val maxRadius = (minOf(size.width, size.height) / 2f) - 10.dp.toPx()
        if (maxRadius <= 0f) return@Canvas

        val innerOrbitRadius = maxRadius * 0.56f
        val outerOrbitRadius = maxRadius * 0.86f
        val strokeThin = 0.75.dp.toPx()
        val lineStroke = 0.65.dp.toPx()

        drawCircle(
            color = SevenTapsCosmicPalette.WarmBronzeMuted.copy(alpha = 0.24f * traceProgress),
            radius = innerOrbitRadius,
            center = center,
            style = Stroke(width = strokeThin),
        )
        drawCircle(
            color = SevenTapsCosmicPalette.WarmBronzeMuted.copy(alpha = 0.14f * traceProgress),
            radius = outerOrbitRadius,
            center = center,
            style = Stroke(width = strokeThin),
        )

        val positions = ArrayList<Offset>(SevenConstellationNodes.size)
        for (node in SevenConstellationNodes) {
            val radians = ((node.angleDegrees + driftDegrees) * (PI / 180.0))
            val radius = maxRadius * node.radiusFraction
            positions.add(
                Offset(
                    x = center.x + (cos(radians) * radius).toFloat(),
                    y = center.y + (sin(radians) * radius).toFloat(),
                ),
            )
        }

        val segmentCount = positions.size
        val scaledProgress = traceProgress * segmentCount
        for (i in 0 until segmentCount) {
            val segAlpha = (scaledProgress - i).coerceIn(0f, 1f)
            if (segAlpha <= 0f) continue
            val start = positions[i]
            val end = positions[(i + 1) % segmentCount]
            val interpolatedEnd = Offset(
                x = start.x + (end.x - start.x) * segAlpha,
                y = start.y + (end.y - start.y) * segAlpha,
            )
            drawLine(
                color = SevenTapsCosmicPalette.WarmBronzeMuted.copy(alpha = 0.28f * traceProgress),
                start = start,
                end = interpolatedEnd,
                strokeWidth = lineStroke,
            )
        }

        for (i in SevenConstellationNodes.indices) {
            val node = SevenConstellationNodes[i]
            val pos = positions[i]
            val starRadius = node.radiusDp.toPx()
            val starAlpha = traceProgress.coerceIn(0f, 1f)
            if (node.emphasized) {
                drawCircle(
                    color = SevenTapsCosmicPalette.WarmBronze.copy(alpha = 0.22f * starAlpha),
                    radius = starRadius * 2.8f,
                    center = pos,
                )
            }
            drawCircle(
                color = (
                    if (node.emphasized) {
                        SevenTapsCosmicPalette.ConstellationStarBright
                    } else {
                        SevenTapsCosmicPalette.WarmBronze
                    }
                    ).copy(alpha = (if (node.emphasized) 0.94f else 0.72f) * starAlpha),
                radius = starRadius,
                center = pos,
            )
        }
    }
}
