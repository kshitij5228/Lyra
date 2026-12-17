package app.lyra.music.ui.secrets

import android.view.Window
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.lyra.music.R
import app.lyra.music.data.secrets.EasterEggStore
import app.lyra.music.data.secrets.LostSignalController
import app.lyra.music.data.secrets.LostSignalMessage
import app.lyra.music.data.secrets.LostSignalPhase
import app.lyra.music.data.secrets.LostSignalWaveform
import app.lyra.music.ui.utils.LocalAppHapticsConfig
import app.lyra.music.ui.utils.LocalReducedMotion
import app.lyra.music.ui.components.lyraPressFeedback
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraMotion
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private object LostSignalPalette {
    val ObsidianVoid = Color(0xFF06070B)
    val ObsidianCard = Color(0xFF0E1016)
    val ObsidianGlow = Color(0xFF21170E)
    val AmberBronze = Color(0xFFDFB47A)
    val AmberBronzeMuted = Color(0xFFA67844)
    val WarmChampagne = Color(0xFFF4DEC0)
    val PrimaryInk = Color(0xFFF2EDE6)
    val SecondaryInk = Color(0xFFB5ADA3)
    val Hairline = Color(0xFF272420)
}

/**
 * Offline mysterious transmission experience triggered exclusively by a 600ms long-press
 * on [LyraSignalStrip]. Completely soundless and non-disruptive to active music playback.
 */
@Composable
fun LostSignalOverlay(
    onDismiss: () -> Unit,
) {
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val reducedMotion = LocalReducedMotion.current
    val hapticsEnabled = LocalAppHapticsConfig.current.enabled
    val haptics = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    val controller = remember { LostSignalController(skipInitialization = reducedMotion) }
    val context = LocalContext.current
    val easterEggStore = remember(context) { EasterEggStore.get(context) }
    var phase by remember { mutableStateOf(controller.phase) }
    var stability by remember { mutableFloatStateOf(controller.stability) }
    var isTouchingSignal by remember { mutableStateOf(false) }
    var recoveredMessage by remember { mutableStateOf<LostSignalMessage?>(null) }

    LaunchedEffect(reducedMotion) {
        if (controller.phase == LostSignalPhase.INITIALIZING) {
            delay(if (reducedMotion) 0L else 780L)
            controller.completeInitialization()
            phase = controller.phase
        }
    }

    var wavePhaseRad by remember { mutableFloatStateOf(0f) }
    var jitterStep by remember { mutableIntStateOf(0) }

    LaunchedEffect(lifecycleOwner, reducedMotion) {
        if (reducedMotion) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var lastNanos = 0L
            var stepAccumulator = 0f
            while (isActive) {
                withFrameNanos { frameNanos ->
                    if (lastNanos != 0L) {
                        val dtSec = ((frameNanos - lastNanos).coerceIn(0L, 64_000_000L)) / 1_000_000_000f
                        val speed = when {
                            phase == LostSignalPhase.RECOVERED -> 1.15f
                            isTouchingSignal -> 3.4f
                            else -> 2.1f
                        }
                        wavePhaseRad = (wavePhaseRad + dtSec * speed) % (2f * PI.toFloat() * 12f)
                        stepAccumulator += dtSec
                        if (stepAccumulator >= 0.14f) {
                            stepAccumulator = 0f
                            jitterStep++
                        }
                    }
                    lastNanos = frameNanos
                }
            }
        }
    }

    val animatedStability by animateFloatAsState(
        targetValue = stability,
        animationSpec = tween(durationMillis = if (reducedMotion) 0 else 180, easing = FastOutSlowInEasing),
        label = "lostSignalStability",
    )

    fun performStabilizeDelta(delta: Float) {
        val justRecovered = controller.advanceStabilization(delta)
        stability = controller.stability
        phase = controller.phase
        if (justRecovered) {
            if (recoveredMessage == null) {
                recoveredMessage = easterEggStore.nextLostSignalMessage()
            }
            if (hapticsEnabled) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            }
        }
    }

    fun performTapPulse() {
        val justRecovered = controller.pulseStabilize()
        stability = controller.stability
        phase = controller.phase
        if (justRecovered && recoveredMessage == null) {
            recoveredMessage = easterEggStore.nextLostSignalMessage()
        }
        if (hapticsEnabled) {
            haptics.performHapticFeedback(
                if (justRecovered) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove,
            )
        }
    }

    val fragmentHeader = stringResource(R.string.lyra_secret_lost_signal_fragment_header)
    val hiddenMessage = stringResource(R.string.lyra_secret_lost_signal_hidden_message)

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
        ConfigureLostSignalWindow(dialogWindow)
        BackHandler(enabled = true, onBack = onDismiss)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(LostSignalPalette.ObsidianVoid),
        ) {
            // Subtle warm amber glow behind signal area
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                LostSignalPalette.ObsidianGlow.copy(
                                    alpha = if (phase == LostSignalPhase.RECOVERED) 0.56f else 0.34f,
                                ),
                                LostSignalPalette.ObsidianVoid,
                            ),
                            radius = 960f,
                        ),
                    ),
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(horizontal = spacing.space5, vertical = spacing.space3),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.lyra_secret_lost_signal_title),
                            style = typography.studioLabel,
                            color = LostSignalPalette.AmberBronze,
                            modifier = Modifier.semantics { heading() },
                        )
                        val statusBanner = when (phase) {
                            LostSignalPhase.INITIALIZING -> stringResource(R.string.lyra_secret_lost_signal_status_init)
                            LostSignalPhase.DETECTED -> stringResource(R.string.lyra_secret_lost_signal_status_detected)
                            LostSignalPhase.RECOVERED -> stringResource(R.string.lyra_secret_lost_signal_status_recovered)
                        }
                        Text(
                            text = statusBanner,
                            style = typography.studioTimecode,
                            color = if (phase == LostSignalPhase.RECOVERED) {
                                LostSignalPalette.WarmChampagne
                            } else {
                                LostSignalPalette.SecondaryInk
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    IconButton(
                        onClick = {
                            if (hapticsEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            onDismiss()
                        },
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    ) {
                        Icon(
                            imageVector = LyraIcons.Close,
                            contentDescription = stringResource(R.string.lyra_secret_lost_signal_cd_close),
                            tint = LostSignalPalette.PrimaryInk,
                        )
                    }
                }

                // Centered storytelling + interactive signal visualization
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = when (phase) {
                            LostSignalPhase.INITIALIZING -> stringResource(R.string.lyra_secret_lost_signal_status_init)
                            LostSignalPhase.DETECTED -> stringResource(R.string.lyra_secret_lost_signal_status_detected)
                            LostSignalPhase.RECOVERED -> stringResource(R.string.lyra_secret_lost_signal_status_recovered)
                        },
                        style = typography.headlineSection,
                        color = if (phase == LostSignalPhase.RECOVERED) {
                            LostSignalPalette.WarmChampagne
                        } else {
                            LostSignalPalette.AmberBronze
                        },
                        textAlign = TextAlign.Center,
                    )

                    Spacer(modifier = Modifier.height(spacing.space5))

                    // Interactive signal waveform surface: drag/hold directly on wave OR tap to stabilize
                    Surface(
                        shape = LyraShapes.Card,
                        color = LostSignalPalette.ObsidianCard,
                        border = BorderStroke(
                            width = spacing.hairline,
                            color = if (phase == LostSignalPhase.RECOVERED || isTouchingSignal) {
                                LostSignalPalette.AmberBronze.copy(alpha = 0.72f)
                            } else {
                                LostSignalPalette.Hairline
                            },
                        ),
                        modifier = Modifier
                            .widthIn(max = 380.dp)
                            .fillMaxWidth()
                            .height(148.dp)
                            .pointerInput(phase) {
                                if (phase == LostSignalPhase.RECOVERED) return@pointerInput
                                val touchSlop = viewConfiguration.touchSlop
                                awaitPointerEventScope {
                                    while (phase != LostSignalPhase.RECOVERED) {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        isTouchingSignal = true
                                        var moved = false
                                        var holdJob = coroutineScope.launch {
                                            while (isActive && isTouchingSignal && phase != LostSignalPhase.RECOVERED) {
                                                delay(36L)
                                                performStabilizeDelta(0.035f)
                                            }
                                        }
                                        var lastPos = down.position
                                        try {
                                            while (isTouchingSignal && phase != LostSignalPhase.RECOVERED) {
                                                val event = awaitPointerEvent()
                                                val change = event.changes.firstOrNull { it.id == down.id }
                                                    ?: event.changes.firstOrNull()
                                                if (change == null || !change.pressed) {
                                                    if (!moved) {
                                                        performTapPulse()
                                                    }
                                                    break
                                                }
                                                val stepDist = (change.position - lastPos).getDistance()
                                                if ((change.position - down.position).getDistance() > touchSlop) {
                                                    moved = true
                                                    performStabilizeDelta((stepDist / 540f).coerceIn(0f, 0.08f))
                                                }
                                                lastPos = change.position
                                                change.consume()
                                            }
                                        } finally {
                                            isTouchingSignal = false
                                            holdJob.cancel()
                                        }
                                    }
                                }
                            },
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            LostSignalWaveformCanvas(
                                phaseRad = wavePhaseRad,
                                stability = animatedStability,
                                isTouching = isTouchingSignal,
                                isRecovered = phase == LostSignalPhase.RECOVERED,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = spacing.space3, vertical = spacing.space3),
                            )

                            val percent = (animatedStability * 100f).roundToInt().coerceIn(0, 100)
                            Text(
                                text = if (phase == LostSignalPhase.RECOVERED) {
                                    "100%"
                                } else {
                                    stringResource(R.string.lyra_secret_lost_signal_lock_percent, percent)
                                },
                                style = typography.studioTelemetry,
                                color = if (phase == LostSignalPhase.RECOVERED) {
                                    LostSignalPalette.WarmChampagne
                                } else {
                                    LostSignalPalette.SecondaryInk
                                },
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(spacing.space3),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(spacing.space5))

                    // Transmission Fragment / Decoded Message Card
                    Surface(
                        shape = LyraShapes.Card,
                        color = LostSignalPalette.ObsidianCard,
                        border = BorderStroke(
                            width = spacing.hairline,
                            color = if (phase == LostSignalPhase.RECOVERED) {
                                LostSignalPalette.AmberBronzeMuted.copy(alpha = 0.65f)
                            } else {
                                LostSignalPalette.Hairline
                            },
                        ),
                        modifier = Modifier
                            .widthIn(max = 380.dp)
                            .fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = spacing.space4, vertical = spacing.space4),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(spacing.space3),
                        ) {
                            val activeTitle = recoveredMessage?.title ?: fragmentHeader
                            val activeBody = recoveredMessage?.body ?: hiddenMessage

                            Text(
                                text = if (phase == LostSignalPhase.RECOVERED) {
                                    activeTitle.uppercase()
                                } else {
                                    LostSignalWaveform.decodeFragmentedText(
                                        target = activeTitle,
                                        stability = animatedStability,
                                        jitterStep = jitterStep,
                                    )
                                },
                                style = typography.studioLabel,
                                color = LostSignalPalette.AmberBronze,
                                textAlign = TextAlign.Center,
                            )

                            Text(
                                text = if (phase == LostSignalPhase.RECOVERED) {
                                    activeBody
                                } else {
                                    LostSignalWaveform.decodeFragmentedText(
                                        target = activeBody,
                                        stability = animatedStability,
                                        jitterStep = jitterStep + 3,
                                    )
                                },
                                style = if (phase == LostSignalPhase.RECOVERED) {
                                    typography.displayEditorialQuote
                                } else {
                                    typography.bodyPrimary.copy(fontWeight = FontWeight.Medium)
                                },
                                color = LostSignalPalette.PrimaryInk,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(spacing.space5))

                    // Bottom interaction prompt / Return CTA
                    if (phase != LostSignalPhase.RECOVERED) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(spacing.space3),
                        ) {
                            Text(
                                text = stringResource(R.string.lyra_secret_lost_signal_instruction),
                                style = typography.bodySecondary,
                                color = LostSignalPalette.SecondaryInk,
                                textAlign = TextAlign.Center,
                            )

                            val stabilizeInteraction = remember { MutableInteractionSource() }
                            Surface(
                                onClick = { performTapPulse() },
                                shape = LyraShapes.Pill,
                                color = LostSignalPalette.ObsidianCard,
                                contentColor = LostSignalPalette.AmberBronze,
                                border = BorderStroke(
                                    width = spacing.hairline,
                                    color = LostSignalPalette.AmberBronzeMuted.copy(alpha = 0.65f),
                                ),
                                interactionSource = stabilizeInteraction,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .heightIn(min = spacing.minTouchTarget)
                                    .lyraPressFeedback(stabilizeInteraction, enabled = phase != LostSignalPhase.INITIALIZING),
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = spacing.space5, vertical = spacing.space3),
                                ) {
                                    Text(
                                        text = stringResource(R.string.lyra_secret_lost_signal_stabilize_button),
                                        style = typography.actionLabel,
                                        color = LostSignalPalette.AmberBronze,
                                    )
                                }
                            }
                        }
                    } else {
                        val returnInteraction = remember { MutableInteractionSource() }
                        Surface(
                            onClick = {
                                if (hapticsEnabled) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                onDismiss()
                            },
                            shape = LyraShapes.Pill,
                            color = LostSignalPalette.ObsidianCard,
                            contentColor = LostSignalPalette.WarmChampagne,
                            border = BorderStroke(
                                width = spacing.hairline,
                                color = LostSignalPalette.AmberBronzeMuted.copy(alpha = 0.65f),
                            ),
                            interactionSource = returnInteraction,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .heightIn(min = spacing.minTouchTarget)
                                .lyraPressFeedback(returnInteraction, enabled = true),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = spacing.space6, vertical = spacing.space3),
                            ) {
                                Text(
                                    text = stringResource(R.string.lyra_secret_lost_signal_return_action),
                                    style = typography.actionLabel,
                                    color = LostSignalPalette.WarmChampagne,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LostSignalWaveformCanvas(
    phaseRad: Float,
    stability: Float,
    isTouching: Boolean,
    isRecovered: Boolean,
    modifier: Modifier = Modifier,
) {
    val wavePath = remember { Path() }
    val echoPath = remember { Path() }

    Canvas(modifier = modifier) {
        val midY = size.height / 2f
        val maxAmp = size.height * 0.36f
        val width = size.width
        if (width <= 0f || maxAmp <= 0f) return@Canvas

        // Whisper-thin centerline and subtle static scan hairlines (fade out when signal stabilizes)
        drawLine(
            color = LostSignalPalette.Hairline.copy(alpha = 0.7f),
            start = Offset(0f, midY),
            end = Offset(width, midY),
            strokeWidth = 0.8.dp.toPx(),
        )

        val interferenceAlpha = ((1f - stability) * 0.22f).coerceIn(0f, 0.22f)
        if (interferenceAlpha > 0.01f) {
            for (band in 1..4) {
                val bandOffset = (((phaseRad * 19f + band * 31f) % size.height))
                drawLine(
                    color = LostSignalPalette.AmberBronzeMuted.copy(alpha = interferenceAlpha),
                    start = Offset(0f, bandOffset),
                    end = Offset(width, bandOffset),
                    strokeWidth = 0.6.dp.toPx(),
                )
            }
        }

        // Preallocated wave paths
        wavePath.reset()
        echoPath.reset()
        val samples = 112
        for (i in 0..samples) {
            val xNorm = i / samples.toFloat()
            val px = xNorm * width
            val dispPrimary = LostSignalWaveform.sampleDisplacement(xNorm, phaseRad, stability)
            val dispEcho = LostSignalWaveform.sampleDisplacement(xNorm, -phaseRad * 0.8f + 1.1f, stability) * 0.52f
            val py = midY + dispPrimary * maxAmp
            val ey = midY + dispEcho * maxAmp
            if (i == 0) {
                wavePath.moveTo(px, py)
                echoPath.moveTo(px, ey)
            } else {
                wavePath.lineTo(px, py)
                echoPath.lineTo(px, ey)
            }
        }

        drawPath(
            path = echoPath,
            color = LostSignalPalette.AmberBronzeMuted.copy(alpha = if (isRecovered) 0.25f else 0.36f),
            style = Stroke(width = 1.1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            path = wavePath,
            color = when {
                isRecovered -> LostSignalPalette.WarmChampagne.copy(alpha = 0.94f)
                isTouching -> LostSignalPalette.AmberBronze
                else -> LostSignalPalette.AmberBronze.copy(alpha = 0.82f)
            },
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun ConfigureLostSignalWindow(window: Window?) {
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
