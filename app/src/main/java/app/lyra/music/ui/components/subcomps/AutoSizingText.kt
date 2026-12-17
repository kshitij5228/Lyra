package app.lyra.music.ui.components.subcomps

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.ParagraphIntrinsics
import androidx.compose.ui.text.resolveDefaults
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun AutoSizingTextToFill(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    minFontSize: TextUnit = 8.sp,
    fontFamily: FontFamily? = null,
    fontWeight: FontWeight? = null,
    maxFontSizeLimit: TextUnit = 100.sp, // Practical upper bound for the search
    lineHeightRatio: Float = 1.2f, // Line-height multiplier (e.g., 1.2f adds 20% spacing)
    maxLines: Int = Int.MAX_VALUE
) {
    // TextMeasurer measures candidate text layouts efficiently.
    val textMeasurer = rememberTextMeasurer()
    // Density is needed to convert dp bounds to pixels.
    val density = LocalDensity.current

    // State holding the resolved font size.
    val currentFontSizeState = remember { mutableStateOf(minFontSize) }
    var currentFontSize by currentFontSizeState
    // State tracking whether sizing finished so the text can draw.
    var readyToDraw by remember { mutableStateOf(false) }

    // BoxWithConstraints provides the available maxWidth and maxHeight.
    BoxWithConstraints(modifier = modifier) {
        // Convert dp constraints to pixel bounds once per layout size.
        val maxWidthPx = with(density) { maxWidth.toPx() }.toInt()
        val maxHeightPx = with(density) { maxHeight.toPx() }.toInt()

        // LaunchedEffect recalculates whenever text, style, font bounds,
        // line-height ratio, or container constraints change.
        LaunchedEffect(text, style, minFontSize, maxFontSizeLimit, lineHeightRatio, maxLines, maxWidthPx, maxHeightPx) {
            readyToDraw = false // Mark sizing as pending recalculation.
            var bestFitFontSize = minFontSize // Start assuming the minimum font size.

            // Ensure search bounds are valid.
            var lowerBoundSp = minFontSize.value
            var upperBoundSp = maxFontSizeLimit.value.coerceAtLeast(minFontSize.value)

            // If the search range is invalid (e.g., min > max limit), fall back to minFontSize.
            if (lowerBoundSp > upperBoundSp + 0.01f) {
                currentFontSize = minFontSize
                readyToDraw = true
                return@LaunchedEffect
            }

            // 1. Check whether minFontSize (and its lineHeight) already overflows.
            val minFontEffectiveLineHeight = minFontSize * lineHeightRatio
            val minFontEffectiveStyle = style.copy(
                fontSize = minFontSize,
                lineHeight = minFontEffectiveLineHeight
            )
            val minFontLayoutResult = textMeasurer.measure(
                text = AnnotatedString(text),
                style = minFontEffectiveStyle,
                overflow = TextOverflow.Clip, // Use Clip for accurate overflow measurement.
                softWrap = true,
                maxLines = maxLines, // Allow all configured lines during measurement.
                constraints = Constraints(
                    maxWidth = maxWidthPx.coerceAtLeast(0), // Clamp to non-negative pixels.
                    maxHeight = maxHeightPx.coerceAtLeast(0) // Clamp to non-negative pixels.
                )
            )

            if (minFontLayoutResult.hasVisualOverflow) {
                // Even minFontSize overflows; use minFontSize and clip/truncate on render.
                currentFontSize = minFontSize
                readyToDraw = true
                return@LaunchedEffect
            } else {
                // minFontSize fits, so use it as our initial best fit.
                bestFitFontSize = minFontSize
            }

            // 2. Binary search for the largest font size that fits within bounds.
            // Run a fixed iteration count for predictable convergence.
            repeat(15) { // 15 iterations give ample sp precision.
                // Stop early once the remaining search window is tiny.
                if (upperBoundSp - lowerBoundSp < 0.1f) {
                    currentFontSize = bestFitFontSize
                    readyToDraw = true
                    return@LaunchedEffect // Exit LaunchedEffect early.
                }

                val midSp = (lowerBoundSp + upperBoundSp) / 2f
                val candidateFontSize = midSp.sp

                // Skip measuring sizes smaller than the current best fit if already checked.
                if (candidateFontSize.value < bestFitFontSize.value && candidateFontSize.value < midSp) {
                    lowerBoundSp = midSp + 0.01f // Continue searching the upper half.
                    return@repeat // Skip the rest of this repeat iteration.
                }

                // Compute lineHeight dynamically from candidateFontSize.
                val currentEffectiveLineHeight = candidateFontSize * lineHeightRatio
                val candidateStyle = style.copy(
                    fontSize = candidateFontSize,
                    lineHeight = currentEffectiveLineHeight
                )

                val layoutResult = textMeasurer.measure(
                    text = AnnotatedString(text),
                    style = candidateStyle,
                    overflow = TextOverflow.Clip,
                    softWrap = true,
                    maxLines = maxLines,
                    constraints = Constraints(
                        maxWidth = maxWidthPx.coerceAtLeast(0),
                        maxHeight = maxHeightPx.coerceAtLeast(0)
                    )
                )

                if (layoutResult.hasVisualOverflow) {
                    // Candidate size is too large (overflows width or height).
                    upperBoundSp = midSp - 0.01f
                } else {
                    // Candidate size fits; record new best fit and try a larger size.
                    bestFitFontSize = candidateFontSize
                    lowerBoundSp = midSp + 0.01f
                }
            }

            currentFontSize = bestFitFontSize
            readyToDraw = true
        }

        // Render the Text only once the fitting font size is resolved.
        if (readyToDraw) {
            // Apply the computed fontSize and lineHeight to the final Text.
            val finalEffectiveLineHeight = currentFontSize * lineHeightRatio
            Text(
                text = text,
                modifier = Modifier, // The Text modifier does not need fillMaxSize here.
                style = style.copy(
                    fontSize = currentFontSize,
                    lineHeight = finalEffectiveLineHeight
                ),
                fontFamily = fontFamily,
                fontWeight = fontWeight,
                overflow = TextOverflow.Ellipsis, // Truncate with ellipsis if text still overflows.
                softWrap = true,
                // Font size was chosen so all lines fit within the available height.
                maxLines = maxLines
            )
        }
    }
}