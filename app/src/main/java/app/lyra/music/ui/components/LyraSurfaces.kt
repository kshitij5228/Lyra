package app.lyra.music.ui.components

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Dimension
import coil.size.Size
import app.lyra.music.data.spotify.largestSpotifyImage
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraElevation
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme

/**
 * Matte architectural container card bordered by a crisp `1dp` structural hairline.
 * Replaces glass blur surfaces cleanly across Listen, Discover, Shelf, and Settings.
 */
@Composable
fun LyraCard(
    modifier: Modifier = Modifier,
    shape: Shape = LyraShapes.Card,
    containerColor: Color = LyraTheme.colors.surfaceLow,
    borderColor: Color = LyraTheme.colors.hairline,
    showHairline: Boolean = true,
    elevation: Dp = LyraElevation.Flat,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val border = if (showHairline) BorderStroke(LyraTheme.spacing.hairline, borderColor) else null
    if (onClick == null) {
        Surface(
            modifier = modifier,
            shape = shape,
            color = containerColor,
            contentColor = LyraTheme.colors.primaryText,
            shadowElevation = elevation,
            border = border,
        ) {
            Column(content = content)
        }
    } else {
        val interactionSource = remember { MutableInteractionSource() }
        Surface(
            onClick = onClick,
            modifier = modifier.lyraPressFeedback(interactionSource),
            shape = shape,
            color = containerColor,
            contentColor = LyraTheme.colors.primaryText,
            shadowElevation = elevation,
            border = border,
            interactionSource = interactionSource,
        ) {
            Column(content = content)
        }
    }
}

/** `1dp` structural divider calibrated for Archival Paper & Obsidian Studio contrast. */
@Composable
fun LyraDivider(
    modifier: Modifier = Modifier,
    insetStart: Dp = 0.dp,
    color: Color = LyraTheme.colors.hairline,
) {
    HorizontalDivider(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = insetStart),
        thickness = LyraTheme.spacing.hairline,
        color = color,
    )
}

/**
 * Editorial grouped block container for Settings, Audio Signal Chain stages, and metadata lists.
 */
@Composable
fun LyraGroupedSection(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    trailing: @Composable RowScope.() -> Unit = {},
    containerColor: Color = LyraTheme.colors.surfaceLow,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.space2),
    ) {
        if (title != null || subtitle != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.space1),
                verticalAlignment = Alignment.Bottom,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    if (title != null) {
                        Text(
                            text = title,
                            style = typography.headlineSection,
                            color = colors.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            style = typography.bodySecondary,
                            color = colors.secondaryText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                trailing()
            }
        }
        LyraCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = containerColor,
            shape = LyraShapes.Card,
            content = content,
        )
    }
}

private val YtmSizePattern = Regex("w\\d+-h\\d+")
private val YtmSquarePattern = Regex("=s\\d+")

/** Selects bounded decode dimensions aligned with artwork visual size so list scroll avoids oversized bitmaps. */
internal fun lyraBoundedArtworkSize(visualSize: Dp, requested: Size?): Size {
    if (requested != null) return safeAlbumArtTargetSize(requested)
    if (visualSize == Dp.Unspecified) return Size(256, 256)
    return when {
        visualSize <= 64.dp -> Size(128, 128)
        visualSize <= 160.dp -> Size(256, 256)
        else -> Size(480, 480)
    }
}

/**
 * Normalizes Spotify and Google/YouTube artwork URLs to consistent bounded dimensions so Coil
 * reuses memory/disk cache entries across Listen, Discover, Search, and Shelf.
 */
internal fun lyraNormalizeArtworkModel(model: Any?, targetPx: Int): Any? {
    val rawUrl = model as? String ?: return model
    val expanded = largestSpotifyImage(rawUrl) ?: return rawUrl
    if (!expanded.contains("googleusercontent.com") && !expanded.contains("ggpht.com")) {
        return expanded
    }
    return expanded
        .replace(YtmSizePattern, "w$targetPx-h$targetPx")
        .replace(YtmSquarePattern, "=s$targetPx")
}

/**
 * Framed cover artwork with `1dp` edge hairline so black covers stay crisp on `#151515`
 * and ivory covers stay distinct on `#F7F7F5`.
 *
 * Optimized for smooth scroll performance: uses single-pass [AsyncImage] rendering without a
 * permanently overdrawn child placeholder stack, hardware-backed bitmaps, and bounded decode sizes.
 */
@Composable
fun LyraArtworkFrame(
    imageModel: Any?,
    contentDescription: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    isArtist: Boolean = false,
    shape: Shape = if (isArtist) LyraShapes.ArtistCircle else LyraShapes.ArtworkCard,
    targetSize: Size? = null,
    crossfadeMillis: Int = 0,
) {
    val frameShape = if (isArtist) LyraShapes.ArtistCircle else shape
    val resolvedSize = remember(size, targetSize) { lyraBoundedArtworkSize(size, targetSize) }
    val sizedModifier = if (size == Dp.Unspecified) modifier else modifier.size(size)
    LyraCoverBox(
        imageModel = imageModel,
        contentDescription = contentDescription,
        modifier = sizedModifier,
        isArtist = isArtist,
        shape = frameShape,
        targetSize = resolvedSize,
        crossfadeMillis = crossfadeMillis,
    )
}

/**
 * Flexible aspect-ratio editorial artwork container using single-pass hardware [AsyncImage] loading,
 * bounded decode dimensions, normalized CDN URLs, and crisp `1dp` edge hairline.
 */
@Composable
fun LyraCoverBox(
    imageModel: Any?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    isArtist: Boolean = false,
    shape: Shape = if (isArtist) LyraShapes.ArtistCircle else LyraShapes.ArtworkCard,
    targetSize: Size = Size(256, 256),
    crossfadeMillis: Int = 0,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val colors = LyraTheme.colors
    val frameShape = if (isArtist) LyraShapes.ArtistCircle else shape
    val frameModifier = modifier
        .clip(frameShape)
        .background(colors.surfaceHigh)
        .border(LyraTheme.spacing.hairline, colors.artworkHairline, frameShape)

    when (imageModel) {
        null -> Box(
            modifier = frameModifier,
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (isArtist) LyraIcons.Person else LyraIcons.MusicNote,
                contentDescription = contentDescription,
                tint = colors.tertiaryText,
                modifier = Modifier.size(22.dp),
            )
        }
        is ImageVector -> Image(
            imageVector = imageModel,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = frameModifier,
        )
        is Painter -> Image(
            painter = imageModel,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = frameModifier,
        )
        is ImageBitmap -> Image(
            bitmap = imageModel,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = frameModifier,
        )
        is Bitmap -> Image(
            bitmap = imageModel.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = frameModifier,
        )
        else -> {
            val context = LocalContext.current
            val boundedTarget = remember(targetSize) { safeAlbumArtTargetSize(targetSize) }
            val targetPx = remember(boundedTarget) {
                (boundedTarget.width as? Dimension.Pixels)?.px ?: 256
            }
            val normalizedModel = remember(imageModel, targetPx) {
                lyraNormalizeArtworkModel(imageModel, targetPx)
            }
            val request = remember(context, normalizedModel, boundedTarget, crossfadeMillis, imageModel) {
                val cachedPlaceholderKey = if (targetPx > 256 && imageModel is String &&
                    (imageModel.contains("googleusercontent.com") || imageModel.contains("ggpht.com"))
                ) {
                    val memCache = coil.Coil.imageLoader(context).memoryCache
                    if (memCache != null) {
                        listOf(256, 128, 96, 512, 1200).firstNotNullOfOrNull { size ->
                            val candidate = lyraNormalizeArtworkModel(imageModel, size) as? String ?: return@firstNotNullOfOrNull null
                            coil.memory.MemoryCache.Key(candidate).takeIf { memCache[it] != null }
                        }
                    } else null
                } else null
                if (normalizedModel is ImageRequest) {
                    normalizedModel.newBuilder(context)
                        .size(boundedTarget)
                        .allowHardware(true)
                        .crossfade(crossfadeMillis)
                        .apply { if (cachedPlaceholderKey != null) placeholderMemoryCacheKey(cachedPlaceholderKey) }
                        .build()
                } else {
                    ImageRequest.Builder(context)
                        .data(normalizedModel)
                        .size(boundedTarget)
                        .allowHardware(true)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .crossfade(crossfadeMillis)
                        .apply { if (cachedPlaceholderKey != null) placeholderMemoryCacheKey(cachedPlaceholderKey) }
                        .build()
                }
            }
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                contentScale = contentScale,
                error = painterResource(LyraIcons.ArtworkPlaceholderRes),
                fallback = painterResource(LyraIcons.ArtworkPlaceholderRes),
                modifier = frameModifier,
            )
        }
    }
}
