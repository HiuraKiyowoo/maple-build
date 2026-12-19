package com.maple.app.ui.components

import android.os.Build
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint

/** Height of the bottom bar floating over tab content; tab lists add it to their bottom padding. */
val LocalNavBarPadding = compositionLocalOf<Dp> { 0.dp }

/** Frosted glass for bars over scrolling content: blur on API 31+, a translucent scrim below that. */
@Composable
fun frostedStyle(): HazeStyle {
    val bg = MaterialTheme.colorScheme.background
    return HazeStyle(
        backgroundColor = bg,
        tints = listOf(HazeTint(bg.copy(alpha = 0.72f))),
        blurRadius = 24.dp,
        noiseFactor = 0f,
    )
}

/** Caps reading screens at 840dp, centred, so tablets don't stretch lines across the whole width. */
fun Modifier.readableWidth(): Modifier = fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 840.dp)

/** Real blur + rim needs Android 12; older phones keep the flat frosted bar so nothing can break there. */
val supportsGlass: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/**
 * Liquid-glass surface for bars that float over scrolling content. Sits on top of [hazeEffect]:
 * the blur still comes from whatever scrolls underneath, this only adds the wet look — a translucent
 * vertical gradient, a specular rim along the top edge and a soft sheen just below it.
 * Below Android 12 the modifier is a no-op, so the bar keeps the plain frosted style.
 */
@Composable
fun Modifier.liquidGlass(shape: Shape = RectangleShape, tint: Color = Color.Transparent): Modifier {
    if (!supportsGlass) return this
    val surface = MaterialTheme.colorScheme.surface
    val fill = Brush.verticalGradient(
        0f to surface.copy(alpha = 0.46f),
        0.55f to surface.copy(alpha = 0.30f),
        1f to surface.copy(alpha = 0.24f),
    )
    val rim = Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.45f),
        0.30f to Color.White.copy(alpha = 0.16f),
        1f to Color.White.copy(alpha = 0.03f),
    )
    val sheenHeight = with(androidx.compose.ui.platform.LocalDensity.current) { 22.dp.toPx() }
    val sheen = Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.10f),
        1f to Color.Transparent,
        startY = 0f,
        endY = sheenHeight,
    )
    return this
        .clip(shape)
        .drawBehind {
            drawRect(fill)
            if (tint.alpha > 0f) drawRect(tint.copy(alpha = 0.22f))
        }
        .drawWithContent {
            drawContent()
            val hair = 1.dp.toPx()
            drawLine(rim, Offset(0f, hair / 2f), Offset(size.width, hair / 2f), hair)
            drawRect(rim, style = Stroke(width = hair), alpha = 0.5f)
            drawRect(sheen, size = androidx.compose.ui.geometry.Size(size.width, sheenHeight))
        }
}
