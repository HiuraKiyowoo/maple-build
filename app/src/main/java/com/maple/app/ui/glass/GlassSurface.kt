/*
 * The one glass surface used by the bar, its selection puck and the detail
 * header: sample → lift saturation → small blur → lens → directional rim.
 *
 * Self-contained on purpose. Call sites decide the shape, the lift and the
 * lens band; the material order lives here so the nav bar and the poster
 * buttons cannot drift apart.
 */
package com.maple.app.ui.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import com.maple.app.ui.glass.backdrop.Backdrop
import com.maple.app.ui.glass.backdrop.drawBackdrop
import com.maple.app.ui.glass.backdrop.effects.blur
import com.maple.app.ui.glass.backdrop.effects.colorControls
import com.maple.app.ui.glass.backdrop.effects.lens
import com.maple.app.ui.glass.backdrop.highlight.Highlight
import com.maple.app.ui.glass.backdrop.highlight.HighlightStyle
import com.maple.app.ui.glass.backdrop.shadow.Shadow

/**
 * A frosted slab of real glass: saturation lift → small blur → full-surface
 * lens, plus a directional rim and a dark outer edge.
 *
 * Children are clipped to [shape]. The rim and shadow are drawn by
 * `drawBackdrop` OUTSIDE that clip, so they stay unclipped — which is the
 * point: a soft shadow that stops at the edge is not a shadow.
 */
@Composable
internal fun GlassSurface(
    backdrop: Backdrop,
    shape: Shape,
    modifier: Modifier = Modifier,
    blur: Dp = GlassSpec.BarBlur,
    lensHeight: Dp = GlassSpec.BarLensHeight,
    lensAmount: Dp = GlassSpec.BarLensAmount,
    lift: Float = GlassSpec.BarBaseLiftDark,
    rimAlpha: Float = GlassSpec.BarRimAlpha,
    outerRimAlpha: Float = GlassSpec.OuterRimAlphaDark,
    /** Replaces the flat white lift when set: lets the bar paint a dark vertical shade instead. */
    shade: Brush? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier
            .drawBackdrop(
                backdrop = backdrop,
                shape = { shape },
                effects = {
                    // Order is load-bearing: colour first, then blur, lens last.
                    colorControls(saturation = GlassSpec.Saturation)
                    blur(blur.toPx())
                    lens(lensHeight.toPx(), lensAmount.toPx())
                },
                highlight = {
                    Highlight(
                        width = GlassSpec.BarRimWidth,
                        style = HighlightStyle.Default(
                            color = Color.White.copy(alpha = rimAlpha),
                            angle = GlassSpec.BarRimAngle,
                        ),
                    )
                },
                shadow = { Shadow.Default },
                onDrawSurface = {
                    if (shade == null) {
                        drawRect(Color.White.copy(alpha = lift))
                    } else {
                        // Fill the shape itself, not the full bounds: the backdrop layer can be
                        // unclipped when it masks its own samplers, so a plain rect would square
                        // off the capsule corners under the shade.
                        val outline = shape.createOutline(size, layoutDirection, this)
                        val path = when (outline) {
                            is Outline.Generic -> outline.path
                            is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
                            else -> null
                        }
                        if (path != null) drawPath(path, brush = shade) else drawRect(brush = shade)
                    }
                },
            )
            // Dark rim AFTER the glass: it must draw over the surface edge, but
            // under the content. Half the stroke stays outside the bounds.
            .outerDarkRim(
                shape = shape,
                width = GlassSpec.OuterRimWidth,
                alpha = outerRimAlpha,
                angle = GlassSpec.OuterRimAngle,
            ),
    ) {
        Box(Modifier.fillMaxSize().clip(shape), content = content)
    }
}
