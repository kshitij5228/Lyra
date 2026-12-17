package app.lyra.music.ui.secrets

import android.view.Window
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.lyra.music.R
import app.lyra.music.data.secrets.RhythmGamePhase
import app.lyra.music.data.secrets.RhythmNode
import app.lyra.music.data.secrets.RhythmProtocolEngine
import app.lyra.music.data.secrets.RhythmStepOutcome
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

private object RhythmPalette {
    val ObsidianVoid = Color(0xFF06080D)
    val ObsidianSurface = Color(0xFF0C1018)
    val ObsidianNodeFill = Color(0xFF0D121B)
    val BronzeHorizonGlow = Color(0xFF3C2714)
    val CelestialAtmosphere = Color(0xFF101926)
    val WarmBronze = Color(0xFFE3B778)
    val WarmBronzeSoft = Color(0xFFA77B46)
    val ChampagneInk = Color(0xFFF3E2C6)
    val CelestialSlate = Color(0xFF8FA7C4)
    val NodeIdleBorder = Color(0xFF334154)
    val PrimaryInk = Color(0xFFF3EFE8)
    val SecondaryInk = Color(0xFFAAB4C2)
    val ErrorDesync = Color(0xFFD9776C)
    val Hairline = Color(0xFF232C3A)
}

private enum class RhythmScreenStage {
    REVEAL,
    GAMEPLAY,
}

/**
 * Redesigned Rhythm Protocol Easter Egg modal featuring a dedicated celestial discovery reveal,
 * circular orbital symbol nodes, distinct gameplay phases, and a serene completion screen.
 */
@Composable
fun RhythmProtocolOverlay(
    onDismiss: () -> Unit,
) {
    val reducedMotion = LocalReducedMotion.current
    val hapticsEnabled = LocalAppHapticsConfig.current.enabled
    val haptics = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var screenStage by rememberSaveable { mutableStateOf(RhythmScreenStage.REVEAL) }
    val engine = remember { RhythmProtocolEngine() }
    var phase by remember { mutableStateOf(engine.phase) }
    var levelNumber by remember { mutableIntStateOf(engine.currentLevelNumber) }
    var sequenceLength by remember { mutableIntStateOf(engine.sequence.size) }
    var inputProgress by remember { mutableIntStateOf(engine.inputIndex) }
    var playbackTrigger by remember { mutableIntStateOf(0) }

    var illuminatedNode by remember { mutableStateOf<RhythmNode?>(null) }
    var feedbackNode by remember { mutableStateOf<Pair<RhythmNode, Boolean>?>(null) }
    var feedbackNonce by remember { mutableIntStateOf(0) }

    fun syncFromEngine() {
        phase = engine.phase
        levelNumber = engine.currentLevelNumber
        sequenceLength = engine.sequence.size
        inputProgress = engine.inputIndex
    }

    LaunchedEffect(screenStage) {
        if (screenStage != RhythmScreenStage.REVEAL) return@LaunchedEffect
        delay(if (reducedMotion) 700L else 1300L)
        engine.startNewGame()
        syncFromEngine()
        screenStage = RhythmScreenStage.GAMEPLAY
        playbackTrigger++
    }

    LaunchedEffect(screenStage, phase, levelNumber, playbackTrigger, lifecycleOwner) {
        if (screenStage != RhythmScreenStage.GAMEPLAY || phase != RhythmGamePhase.SHOWING_SEQUENCE) {
            return@LaunchedEffect
        }
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            illuminatedNode = null
            feedbackNode = null
            delay(460L)
            val dwellMs = engine.stepDwellMs
            for (node in engine.sequence) {
                illuminatedNode = node
                delay(dwellMs)
                illuminatedNode = null
                delay(175L)
            }
            engine.onSequencePlaybackFinished()
            syncFromEngine()
        }
    }

    LaunchedEffect(screenStage, phase) {
        if (screenStage != RhythmScreenStage.GAMEPLAY || phase != RhythmGamePhase.LEVEL_CLEARED) {
            return@LaunchedEffect
        }
        delay(620L)
        engine.advanceToNextLevel()
        syncFromEngine()
        playbackTrigger++
    }

    LaunchedEffect(feedbackNonce) {
        if (feedbackNonce == 0 || feedbackNode == null) return@LaunchedEffect
        delay(220L)
        if (phase != RhythmGamePhase.FAILED_ATTEMPT) {
            feedbackNode = null
        }
    }

    fun handleNodeTap(node: RhythmNode) {
        if (screenStage != RhythmScreenStage.GAMEPLAY || phase != RhythmGamePhase.AWAITING_INPUT) return
        val outcome = engine.submitTap(node)
        syncFromEngine()
        when (outcome) {
            RhythmStepOutcome.STEP_ACCEPTED,
            RhythmStepOutcome.LEVEL_CLEARED,
            -> {
                feedbackNode = node to true
                feedbackNonce++
                if (hapticsEnabled) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }

            RhythmStepOutcome.PROTOCOL_COMPLETED -> {
                feedbackNode = node to true
                feedbackNonce++
                if (hapticsEnabled) {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            }

            RhythmStepOutcome.FAILED -> {
                feedbackNode = node to false
                feedbackNonce++
                if (hapticsEnabled) {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            }

            RhythmStepOutcome.IGNORED -> Unit
        }
    }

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
        ConfigureRhythmWindow(dialogWindow)
        BackHandler(enabled = true, onBack = onDismiss)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(RhythmPalette.ObsidianVoid),
        ) {
            CosmicEclipseAtmosphere(
                isHeroHorizon = screenStage == RhythmScreenStage.REVEAL || phase == RhythmGamePhase.COMPLETED,
                isBrightHorizon = phase == RhythmGamePhase.COMPLETED,
                modifier = Modifier.fillMaxSize(),
            )

            AnimatedContent(
                targetState = when {
                    screenStage == RhythmScreenStage.REVEAL -> 0
                    phase == RhythmGamePhase.COMPLETED -> 2
                    else -> 1
                },
                transitionSpec = {
                    val dur = if (reducedMotion) 0 else 320
                    fadeIn(tween(dur, easing = LyraMotion.EnterEasing)) togetherWith
                        fadeOut(tween(dur / 2, easing = LyraMotion.ExitEasing))
                },
                label = "rhythmProtocolStageTransition",
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding(),
            ) { stageIndex ->
                when (stageIndex) {
                    0 -> RhythmDiscoveryRevealView(
                        reducedMotion = reducedMotion,
                        onClose = {
                            if (hapticsEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            onDismiss()
                        },
                    )

                    1 -> RhythmGameplayView(
                        levelNumber = levelNumber,
                        totalLevels = engine.totalLevels,
                        sequenceLength = sequenceLength,
                        inputProgress = inputProgress,
                        phase = phase,
                        illuminatedNode = illuminatedNode,
                        feedbackNode = feedbackNode,
                        reducedMotion = reducedMotion,
                        onNodeTap = ::handleNodeTap,
                        onRetryLevel = {
                            if (hapticsEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            feedbackNode = null
                            engine.retryCurrentLevel()
                            syncFromEngine()
                            playbackTrigger++
                        },
                        onClose = {
                            if (hapticsEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            onDismiss()
                        },
                    )

                    else -> RhythmCompletionView(
                        reducedMotion = reducedMotion,
                        onPlayAgain = {
                            if (hapticsEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            feedbackNode = null
                            engine.startNewGame()
                            syncFromEngine()
                            playbackTrigger++
                        },
                        onClose = {
                            if (hapticsEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            onDismiss()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun CosmicEclipseAtmosphere(
    isHeroHorizon: Boolean,
    isBrightHorizon: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val glowRadius = minOf(w, h) * 0.62f
        val glowCenter = Offset(w * 0.5f, h * 0.48f)
        val alpha = when {
            isBrightHorizon -> 0.42f
            isHeroHorizon -> 0.34f
            else -> 0.28f
        }
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    RhythmPalette.CelestialAtmosphere.copy(alpha = alpha),
                    Color.Transparent,
                ),
                center = glowCenter,
                radius = glowRadius,
            ),
            center = glowCenter,
            radius = glowRadius,
        )
    }
}

@Composable
private fun RhythmDiscoveryRevealView(
    reducedMotion: Boolean,
    onClose: () -> Unit,
) {
    val spacing = LyraTheme.spacing
    val typography = LyraTheme.typography

    val markAlpha by animateFloatAsState(
        targetValue = 1f,
        animationSpec = tween(durationMillis = if (reducedMotion) 0 else 420, easing = LyraMotion.EnterEasing),
        label = "minimalRevealAlpha",
    )

    Box(modifier = Modifier.fillMaxSize()) {
        IconButton(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(spacing.space3)
                .minimumInteractiveComponentSize(),
        ) {
            Icon(
                imageVector = LyraIcons.Close,
                contentDescription = stringResource(R.string.lyra_secret_rhythm_cd_close),
                tint = RhythmPalette.PrimaryInk,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.space6, vertical = spacing.space8)
                .graphicsLayer { alpha = markAlpha },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            // Subtle minimal orbital mark (no heavy glow or royal crest)
            Canvas(modifier = Modifier.size(44.dp)) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val r = size.minDimension * 0.42f
                drawCircle(
                    color = RhythmPalette.Hairline,
                    radius = r,
                    center = center,
                    style = Stroke(width = 1.dp.toPx()),
                )
                for (angleDeg in listOf(-90f, 0f, 90f, 180f)) {
                    val rad = angleDeg * (PI / 180.0)
                    drawCircle(
                        color = RhythmPalette.WarmBronzeSoft.copy(alpha = 0.85f),
                        radius = 2.dp.toPx(),
                        center = Offset(
                            x = center.x + (r * cos(rad)).toFloat(),
                            y = center.y + (r * sin(rad)).toFloat(),
                        ),
                    )
                }
            }

            Spacer(modifier = Modifier.height(spacing.space4))

            Text(
                text = stringResource(R.string.lyra_secret_rhythm_revealed_kicker).replace("\n", " "),
                style = typography.studioLabel.copy(letterSpacing = 2.2.sp),
                color = RhythmPalette.SecondaryInk,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )

            Spacer(modifier = Modifier.height(spacing.space2))

            Text(
                text = stringResource(R.string.lyra_secret_rhythm_revealed_name),
                style = typography.headlineSection,
                fontWeight = FontWeight.Medium,
                color = RhythmPalette.PrimaryInk,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(spacing.space2))

            Text(
                text = stringResource(R.string.lyra_secret_rhythm_revealed_subtitle),
                style = typography.bodySecondary,
                color = RhythmPalette.SecondaryInk,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun RhythmGameplayView(
    levelNumber: Int,
    totalLevels: Int,
    sequenceLength: Int,
    inputProgress: Int,
    phase: RhythmGamePhase,
    illuminatedNode: RhythmNode?,
    feedbackNode: Pair<RhythmNode, Boolean>?,
    reducedMotion: Boolean,
    onNodeTap: (RhythmNode) -> Unit,
    onRetryLevel: () -> Unit,
    onClose: () -> Unit,
) {
    val spacing = LyraTheme.spacing
    val typography = LyraTheme.typography

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = spacing.space5, vertical = spacing.space3),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Header row matching reference: Left labels, center 5-dot level pips, right close X
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.align(Alignment.CenterStart),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.lyra_secret_rhythm_title),
                    style = typography.studioLabel,
                    color = RhythmPalette.WarmBronze,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(
                        R.string.lyra_secret_rhythm_level_format,
                        levelNumber,
                        totalLevels,
                    ),
                    style = typography.studioTimecode,
                    color = RhythmPalette.SecondaryInk,
                )
            }

            LevelProgressTrack(
                currentLevelIndex = levelNumber - 1,
                totalLevels = totalLevels,
                modifier = Modifier.align(Alignment.Center),
            )

            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .minimumInteractiveComponentSize(),
            ) {
                Icon(
                    imageVector = LyraIcons.Close,
                    contentDescription = stringResource(R.string.lyra_secret_rhythm_cd_close),
                    tint = RhythmPalette.PrimaryInk,
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            val promptText = when (phase) {
                RhythmGamePhase.SHOWING_SEQUENCE -> stringResource(R.string.lyra_secret_rhythm_status_observe)
                RhythmGamePhase.AWAITING_INPUT -> stringResource(R.string.lyra_secret_rhythm_status_input)
                RhythmGamePhase.LEVEL_CLEARED -> stringResource(R.string.lyra_secret_rhythm_status_cleared)
                RhythmGamePhase.FAILED_ATTEMPT -> stringResource(R.string.lyra_secret_rhythm_status_failed)
                RhythmGamePhase.COMPLETED -> stringResource(R.string.lyra_secret_rhythm_status_completed)
            }
            val promptColor = when (phase) {
                RhythmGamePhase.FAILED_ATTEMPT -> RhythmPalette.ErrorDesync
                RhythmGamePhase.LEVEL_CLEARED -> RhythmPalette.WarmBronze
                else -> RhythmPalette.PrimaryInk
            }

            Text(
                text = promptText,
                style = typography.displayEditorialQuote.copy(fontStyle = FontStyle.Italic),
                color = promptColor,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(spacing.space6))

            CircularConstellationMatrix(
                illuminatedNode = illuminatedNode,
                feedbackNode = feedbackNode,
                inputEnabled = phase == RhythmGamePhase.AWAITING_INPUT,
                reducedMotion = reducedMotion,
                onNodeTap = onNodeTap,
            )

            Spacer(modifier = Modifier.height(spacing.space6))

            // Distinct bottom state readout matching Watch / Repeat / Failed cleanly
            when (phase) {
                RhythmGamePhase.SHOWING_SEQUENCE -> {
                    Surface(
                        shape = LyraShapes.Pill,
                        color = RhythmPalette.ObsidianSurface,
                        border = BorderStroke(spacing.hairline, RhythmPalette.Hairline),
                    ) {
                        Text(
                            text = stringResource(R.string.lyra_secret_rhythm_sequence_pill, sequenceLength),
                            style = typography.studioTimecode,
                            color = RhythmPalette.SecondaryInk,
                            modifier = Modifier.padding(horizontal = spacing.space4, vertical = spacing.space2),
                        )
                    }
                }

                RhythmGamePhase.AWAITING_INPUT,
                RhythmGamePhase.LEVEL_CLEARED,
                -> {
                    val targetFraction = (inputProgress.toFloat() / sequenceLength.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val animatedFraction by animateFloatAsState(
                        targetValue = targetFraction,
                        animationSpec = tween(durationMillis = if (reducedMotion) 0 else 180),
                        label = "rhythmProgressBar",
                    )
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(spacing.space2),
                        modifier = Modifier.widthIn(max = 220.dp).fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(
                                R.string.lyra_secret_rhythm_progress_fraction,
                                inputProgress,
                                sequenceLength,
                            ),
                            style = typography.studioTimecode,
                            color = RhythmPalette.PrimaryInk,
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(LyraShapes.Pill)
                                .background(RhythmPalette.Hairline),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(animatedFraction)
                                    .height(3.dp)
                                    .clip(LyraShapes.Pill)
                                    .background(RhythmPalette.WarmBronze),
                            )
                        }
                    }
                }

                RhythmGamePhase.FAILED_ATTEMPT -> {
                    val retryInteraction = remember { MutableInteractionSource() }
                    Surface(
                        onClick = onRetryLevel,
                        shape = LyraShapes.Pill,
                        color = RhythmPalette.ObsidianSurface,
                        contentColor = RhythmPalette.WarmBronze,
                        border = BorderStroke(spacing.hairline, RhythmPalette.WarmBronze.copy(alpha = 0.65f)),
                        interactionSource = retryInteraction,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .heightIn(min = spacing.minTouchTarget)
                            .lyraPressFeedback(retryInteraction, enabled = true),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = spacing.space6, vertical = spacing.space3),
                        ) {
                            Text(
                                text = stringResource(R.string.lyra_secret_rhythm_retry),
                                style = typography.actionLabel,
                                color = RhythmPalette.WarmBronze,
                            )
                        }
                    }
                }

                RhythmGamePhase.COMPLETED -> Unit
            }
        }
    }
}

@Composable
private fun RhythmCompletionView(
    reducedMotion: Boolean,
    onPlayAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val spacing = LyraTheme.spacing
    val typography = LyraTheme.typography

    val crestAlpha by animateFloatAsState(
        targetValue = 1f,
        animationSpec = tween(durationMillis = if (reducedMotion) 0 else 480, easing = LyraMotion.EnterEasing),
        label = "completionCrestAlpha",
    )

    Box(modifier = Modifier.fillMaxSize()) {
        IconButton(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(spacing.space3)
                .minimumInteractiveComponentSize(),
        ) {
            Icon(
                imageVector = LyraIcons.Close,
                contentDescription = stringResource(R.string.lyra_secret_rhythm_cd_close),
                tint = RhythmPalette.PrimaryInk,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.space6, vertical = spacing.space8)
                .graphicsLayer { alpha = crestAlpha },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            MinimalCompletionMark(modifier = Modifier.size(48.dp))

            Spacer(modifier = Modifier.height(spacing.space4))

            Text(
                text = stringResource(R.string.lyra_secret_rhythm_title),
                style = typography.studioLabel.copy(letterSpacing = 2.0.sp),
                color = RhythmPalette.SecondaryInk,
            )

            Spacer(modifier = Modifier.height(spacing.space2))

            Text(
                text = stringResource(R.string.lyra_secret_rhythm_status_completed),
                style = typography.headlineSection,
                fontWeight = FontWeight.Medium,
                color = RhythmPalette.PrimaryInk,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )

            Spacer(modifier = Modifier.height(spacing.space2))

            Text(
                text = stringResource(R.string.lyra_secret_rhythm_completion_body),
                style = typography.bodySecondary,
                color = RhythmPalette.SecondaryInk,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(spacing.space6))

            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.space3),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val playAgainInteraction = remember { MutableInteractionSource() }
                Surface(
                    onClick = onPlayAgain,
                    shape = LyraShapes.Pill,
                    color = RhythmPalette.ObsidianSurface,
                    contentColor = RhythmPalette.SecondaryInk,
                    border = BorderStroke(spacing.hairline, RhythmPalette.Hairline),
                    interactionSource = playAgainInteraction,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .heightIn(min = spacing.minTouchTarget)
                        .lyraPressFeedback(playAgainInteraction, enabled = !reducedMotion),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = spacing.space4, vertical = spacing.space3),
                    ) {
                        Text(
                            text = stringResource(R.string.lyra_secret_rhythm_play_again),
                            style = typography.actionLabel,
                            color = RhythmPalette.SecondaryInk,
                        )
                    }
                }

                val returnInteraction = remember { MutableInteractionSource() }
                Surface(
                    onClick = onClose,
                    shape = LyraShapes.Pill,
                    color = RhythmPalette.ObsidianSurface,
                    contentColor = RhythmPalette.PrimaryInk,
                    border = BorderStroke(spacing.hairline, RhythmPalette.WarmBronzeSoft.copy(alpha = 0.6f)),
                    interactionSource = returnInteraction,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .heightIn(min = spacing.minTouchTarget)
                        .lyraPressFeedback(returnInteraction, enabled = !reducedMotion),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = spacing.space5, vertical = spacing.space3),
                    ) {
                        Text(
                            text = stringResource(R.string.lyra_secret_rhythm_return),
                            style = typography.actionLabel,
                            color = RhythmPalette.PrimaryInk,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LevelProgressTrack(
    currentLevelIndex: Int,
    totalLevels: Int,
    modifier: Modifier = Modifier,
) {
    val spacing = LyraTheme.spacing
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(spacing.space2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0 until totalLevels) {
            val isReached = i <= currentLevelIndex
            val isCurrent = i == currentLevelIndex
            Box(
                modifier = Modifier
                    .size(if (isCurrent) 8.dp else 7.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            isReached -> RhythmPalette.WarmBronze
                            else -> RhythmPalette.Hairline
                        },
                    ),
            )
        }
    }
}

@Composable
private fun CircularConstellationMatrix(
    illuminatedNode: RhythmNode?,
    feedbackNode: Pair<RhythmNode, Boolean>?,
    inputEnabled: Boolean,
    reducedMotion: Boolean,
    onNodeTap: (RhythmNode) -> Unit,
) {
    Box(
        modifier = Modifier
            .size(236.dp),
        contentAlignment = Alignment.Center,
    ) {
        val nodeSize: Dp = 62.dp

        // Delicate orbital ring connecting the 4 diamond-positioned nodes cleanly
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val orbitRadius = (size.minDimension - nodeSize.toPx()) / 2f
            drawCircle(
                color = RhythmPalette.Hairline.copy(alpha = 0.65f),
                radius = orbitRadius,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
        }

        Box(modifier = Modifier.align(Alignment.TopCenter)) {
            OrbitalSymbolNode(
                node = RhythmNode.SOL,
                nodeSize = nodeSize,
                isSequenceLit = illuminatedNode == RhythmNode.SOL,
                feedbackPositive = feedbackNode?.takeIf { it.first == RhythmNode.SOL }?.second,
                enabled = inputEnabled,
                reducedMotion = reducedMotion,
                onClick = { onNodeTap(RhythmNode.SOL) },
            )
        }

        Box(modifier = Modifier.align(Alignment.CenterStart)) {
            OrbitalSymbolNode(
                node = RhythmNode.ARC,
                nodeSize = nodeSize,
                isSequenceLit = illuminatedNode == RhythmNode.ARC,
                feedbackPositive = feedbackNode?.takeIf { it.first == RhythmNode.ARC }?.second,
                enabled = inputEnabled,
                reducedMotion = reducedMotion,
                onClick = { onNodeTap(RhythmNode.ARC) },
            )
        }

        Box(modifier = Modifier.align(Alignment.CenterEnd)) {
            OrbitalSymbolNode(
                node = RhythmNode.PULSE,
                nodeSize = nodeSize,
                isSequenceLit = illuminatedNode == RhythmNode.PULSE,
                feedbackPositive = feedbackNode?.takeIf { it.first == RhythmNode.PULSE }?.second,
                enabled = inputEnabled,
                reducedMotion = reducedMotion,
                onClick = { onNodeTap(RhythmNode.PULSE) },
            )
        }

        Box(modifier = Modifier.align(Alignment.BottomCenter)) {
            OrbitalSymbolNode(
                node = RhythmNode.PHASE,
                nodeSize = nodeSize,
                isSequenceLit = illuminatedNode == RhythmNode.PHASE,
                feedbackPositive = feedbackNode?.takeIf { it.first == RhythmNode.PHASE }?.second,
                enabled = inputEnabled,
                reducedMotion = reducedMotion,
                onClick = { onNodeTap(RhythmNode.PHASE) },
            )
        }
    }
}

@Composable
private fun OrbitalSymbolNode(
    node: RhythmNode,
    nodeSize: Dp,
    isSequenceLit: Boolean,
    feedbackPositive: Boolean?,
    enabled: Boolean,
    reducedMotion: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val lit = isSequenceLit || feedbackPositive == true
    val failed = feedbackPositive == false

    val animMs = if (reducedMotion) 0 else 160
    val borderColor by animateColorAsState(
        targetValue = when {
            failed -> RhythmPalette.ErrorDesync
            lit -> RhythmPalette.ChampagneInk
            else -> RhythmPalette.NodeIdleBorder
        },
        animationSpec = tween(durationMillis = animMs),
        label = "orbitalNodeBorder",
    )
    val glowStrength by animateFloatAsState(
        targetValue = when {
            lit -> 1f
            failed -> 0.55f
            else -> 0f
        },
        animationSpec = tween(durationMillis = animMs),
        label = "orbitalNodeGlow",
    )
    val scale by animateFloatAsState(
        targetValue = if ((lit || failed) && !reducedMotion) 1.045f else 1f,
        animationSpec = LyraMotion.fast(),
        label = "orbitalNodeScale",
    )

    val accessibilityLabel = when (node) {
        RhythmNode.SOL -> "Crescent"
        RhythmNode.ARC -> "Star"
        RhythmNode.PULSE -> "Waveform"
        RhythmNode.PHASE -> "Concentric rings"
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(nodeSize + 14.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        // Subtle bronze radial halo on illumination (drawn outside circle edge cleanly)
        if (glowStrength > 0.01f) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val glowColor = if (failed) RhythmPalette.ErrorDesync else RhythmPalette.WarmBronze
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            glowColor.copy(alpha = 0.34f * glowStrength),
                            glowColor.copy(alpha = 0.12f * glowStrength),
                            Color.Transparent,
                        ),
                    ),
                    radius = size.minDimension / 2f,
                )
            }
        }

        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            color = RhythmPalette.ObsidianNodeFill,
            border = BorderStroke(
                width = if (lit || failed) 1.8.dp else 1.dp,
                color = borderColor,
            ),
            interactionSource = interactionSource,
            modifier = Modifier
                .size(nodeSize)
                .minimumInteractiveComponentSize()
                .lyraPressFeedback(interactionSource, enabled = enabled)
                .semantics {
                    contentDescription = accessibilityLabel
                },
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize(),
            ) {
                OrbitalSymbolCanvas(
                    node = node,
                    lit = lit,
                    failed = failed,
                    modifier = Modifier.size(nodeSize * 0.44f),
                )
            }
        }
    }
}

@Composable
private fun OrbitalSymbolCanvas(
    node: RhythmNode,
    lit: Boolean,
    failed: Boolean,
    modifier: Modifier = Modifier,
) {
    val crescentPath = remember { Path() }
    val outerCirclePath = remember { Path() }
    val innerCutPath = remember { Path() }
    val starPath = remember { Path() }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val center = Offset(w / 2f, h / 2f)
        val radius = minOf(w, h) * 0.42f
        val strokeW = (if (lit) 1.8.dp else 1.25.dp).toPx()

        val symbolColor = when {
            failed -> RhythmPalette.ErrorDesync
            lit -> RhythmPalette.ChampagneInk
            node == RhythmNode.PULSE || node == RhythmNode.PHASE -> RhythmPalette.WarmBronzeSoft.copy(alpha = 0.85f)
            else -> RhythmPalette.CelestialSlate.copy(alpha = 0.82f)
        }

        when (node) {
            RhythmNode.SOL -> {
                // Crescent moon symbol
                outerCirclePath.reset()
                innerCutPath.reset()
                crescentPath.reset()
                outerCirclePath.addOval(
                    androidx.compose.ui.geometry.Rect(
                        center.x - radius,
                        center.y - radius,
                        center.x + radius,
                        center.y + radius,
                    ),
                )
                val offset = radius * 0.42f
                innerCutPath.addOval(
                    androidx.compose.ui.geometry.Rect(
                        center.x - radius + offset,
                        center.y - radius - offset * 0.25f,
                        center.x + radius + offset,
                        center.y + radius - offset * 0.25f,
                    ),
                )
                crescentPath.op(outerCirclePath, innerCutPath, PathOperation.Difference)
                drawPath(path = crescentPath, color = symbolColor)
            }

            RhythmNode.ARC -> {
                // Four-pointed celestial star
                starPath.reset()
                drawStarGlyph(
                    center = center,
                    outerRadius = radius,
                    innerRadius = radius * 0.28f,
                    color = symbolColor,
                    filled = true,
                    strokeWidth = strokeW,
                    reusablePath = starPath,
                )
            }

            RhythmNode.PULSE -> {
                // Symmetric acoustic waveform bars
                val barCount = 7
                val barWidth = (w / 14f).coerceAtLeast(1.5.dp.toPx())
                val gap = (w - barCount * barWidth) / (barCount - 1)
                val barRatios = floatArrayOf(0.28f, 0.56f, 0.82f, 1.0f, 0.82f, 0.56f, 0.28f)
                val corner = CornerRadius(barWidth / 2f, barWidth / 2f)
                for (i in 0 until barCount) {
                    val barH = h * 0.72f * barRatios[i]
                    val x = i * (barWidth + gap)
                    drawRoundRect(
                        color = symbolColor,
                        topLeft = Offset(x, center.y - barH / 2f),
                        size = Size(barWidth, barH),
                        cornerRadius = corner,
                    )
                }
            }

            RhythmNode.PHASE -> {
                // Three concentric orbital rings
                drawCircle(
                    color = symbolColor,
                    radius = radius,
                    center = center,
                    style = Stroke(width = strokeW),
                )
                drawCircle(
                    color = symbolColor.copy(alpha = if (lit) 0.90f else 0.72f),
                    radius = radius * 0.62f,
                    center = center,
                    style = Stroke(width = strokeW),
                )
                drawCircle(
                    color = symbolColor.copy(alpha = if (lit) 0.95f else 0.60f),
                    radius = radius * 0.24f,
                    center = center,
                    style = Stroke(width = strokeW * 0.9f),
                )
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawStarGlyph(
    center: Offset,
    outerRadius: Float,
    innerRadius: Float,
    color: Color,
    filled: Boolean,
    strokeWidth: Float,
    reusablePath: Path = Path(),
) {
    reusablePath.reset()
    val points = 8
    for (i in 0 until points) {
        val r = if (i % 2 == 0) outerRadius else innerRadius
        val angle = (-PI / 2.0) + (i * PI / 4.0)
        val x = center.x + (cos(angle) * r).toFloat()
        val y = center.y + (sin(angle) * r).toFloat()
        if (i == 0) reusablePath.moveTo(x, y) else reusablePath.lineTo(x, y)
    }
    reusablePath.close()
    if (filled) {
        drawPath(path = reusablePath, color = color)
    } else {
        drawPath(
            path = reusablePath,
            color = color,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun MinimalCompletionMark(modifier: Modifier = Modifier) {
    val checkPath = remember { Path() }
    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = minOf(size.width, size.height) * 0.42f
        drawCircle(
            color = RhythmPalette.WarmBronzeSoft.copy(alpha = 0.65f),
            radius = radius,
            center = center,
            style = Stroke(width = 1.2.dp.toPx()),
        )
        checkPath.reset()
        checkPath.moveTo(center.x - radius * 0.32f, center.y + radius * 0.02f)
        checkPath.lineTo(center.x - radius * 0.06f, center.y + radius * 0.28f)
        checkPath.lineTo(center.x + radius * 0.36f, center.y - radius * 0.24f)
        drawPath(
            path = checkPath,
            color = RhythmPalette.PrimaryInk,
            style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun ConfigureRhythmWindow(window: Window?) {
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
