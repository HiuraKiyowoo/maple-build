/*
 * The glass recipe for the floating nav bar and the detail header chips, in one
 * place to read and tune.
 *
 * The numbers come from Kyant0/backdrop's catalog presets (Apache-2.0), as
 * tuned for the iOS-26 style bar that cosmictaserdev-creator/Convx ships. They
 * are reproduced here as plain values — no GPL code is copied.
 *
 * Why these values, in order of how much they change the look:
 *
 * 1. blur is SMALL (3dp). A big blur turns glass into a frosted slab: you stop
 *    seeing the list behind it, and the lens has nothing to bend. This is the
 *    single most common reason a "liquid glass" bar reads as "just blur".
 * 2. saturation is HIGH (2.0x). Real glass concentrates colour; the bar must
 *    make the colours behind it pop, not wash them to grey.
 * 3. the lens runs along the whole pill (height ≈ half the bar height), so the
 *    content bends near every edge instead of only at the very rim.
 * 4. the specular rim is a directional gradient (45°), not a uniform border.
 *    A uniform border reads as a painted stroke; a gradient reads as light.
 * 5. the puck only becomes glass while pressed — at rest it is a flat wash, so
 *    the press itself is what makes the glass appear.
 */
package com.maple.app.ui.glass

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.maple.app.ui.glass.backdrop.Backdrop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.roundToInt

/** Tuning knobs for the glass material. Change here, not at call sites. */
internal object GlassSpec {
    /** Saturation multiplier applied before blur. 1 = no lift, 2 = reference. */
    const val Saturation = 2f

    /** Backdrop blur under the bar. Deliberately small — see the file header. */
    val BarBlur = 3.dp

    /**
     * Lens band for the bar itself. The reference bar is 68dp tall with a
     * 28.8dp band (0.60 × 48dp); this bar is 56dp, so the same *proportion*
     * lands at ~24dp. Keeping the ratio, not the absolute dp, is what makes
     * the warp read the same at a different height.
     */
    val BarLensHeight = 24.dp
    val BarLensAmount = 28.dp

    /** Specular rim: thin, bright, directional. */
    val BarRimWidth = 0.8.dp
    const val BarRimAlpha = 0.30f
    const val BarRimAngle = 45f

    /** White lift painted over the blurred sample; the theme picks the alpha. */
    const val BarBaseLiftDark = 0.15f
    const val BarBaseLiftLight = 0.45f

    /**
     * Dark theme paints a vertical shade instead of the flat white lift: nearly
     * clear at the top, darker toward the bottom. A white lift over a bright
     * poster turned the capsule almost white and the icons vanished; a gradient
     * keeps the glass (art still shows through) while the lower half stays dark
     * enough for the labels. Light theme keeps the white lift.
     */
    val BarShadeDark: Brush = Brush.verticalGradient(
        0f to Color.Black.copy(alpha = 0.04f),
        1f to Color.Black.copy(alpha = 0.44f),
    )

    /**
     * Dark hairline paired with the bright rim. Wider than the light rim so it
     * reads as the outermost layer, dimmer so it does not dirty the glass.
     */
    val OuterRimWidth = 1.6.dp
    const val OuterRimAlphaDark = 0.32f
    const val OuterRimAlphaLight = 0.22f
    const val OuterRimAngle = 45f

    /** Selection puck: refraction only exists while pressed. */
    val PuckLensHeight = 10.dp
    val PuckLensAmount = 14.dp
    /** Full dispersion, as the reference's `chromaticAberration = true` implies. */
    const val PuckAberration = 1f
    val PuckRimWidth = 0.5.dp
    val PuckInnerShadowRadius = 8.dp
    const val PuckInnerShadowAlpha = 0.15f

    /** Flat tint at rest, easing clear as the lens takes over. */
    const val PuckRestWash = 0.10f
    const val PuckPressedShade = 0.03f

    /**
     * Blur under the puck at rest. It fades to zero as the press lens grows,
     * so the surface goes from frosted to optically sharp exactly when the
     * refraction appears. This crossfade is what makes the press read.
     */
    val PuckRestBlur = 8.dp

    /**
     * Small round surfaces over a poster (the detail back button). Same recipe,
     * scaled down so a 44dp circle does not turn into a fish-eye.
     */
    val SmallBlur = 4.dp
    val SmallLensHeight = 14.dp
    val SmallLensAmount = 18.dp
}

/**
 * The dark counterpart to the bright specular rim: a black outline traced on
 * the edge, drawn WITHOUT clipping so half the stroke sits outside the bounds.
 *
 * It is drawn on TWO diagonal axes. Each pass is black at both ends and fades
 * to nothing at its middle, so the two passes swell on opposite sides — every
 * edge gets a dark rim that grows and thins around the shape. A single uniform
 * stroke reads as a painted border; this reads as the shape's own thickness.
 *
 * Normal alpha blend, not Plus: plus-blending black adds nothing. Apply AFTER
 * `drawBackdrop` so it sits over the glass, under the content.
 */
internal fun Modifier.outerDarkRim(
    shape: Shape,
    width: Dp = 1.6.dp,
    alpha: Float = 0.32f,
    angle: Float = 45f,
): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val stroke = Stroke(width = width.toPx())
    val center = Offset(size.width / 2f, size.height / 2f)

    fun flankBrush(axisDeg: Float): Brush {
        val radians = axisDeg * (PI / 180f).toFloat()
        val dir = Offset(cos(radians), sin(radians))
        // Reach so the shape's own corners land on the black ends.
        val reach = dir * (abs(dir.x) * size.width + abs(dir.y) * size.height) / 2f
        return Brush.linearGradient(
            0f to Color.Black.copy(alpha = alpha),
            0.5f to Color.Transparent,
            1f to Color.Black.copy(alpha = alpha),
            start = center - reach,
            end = center + reach,
        )
    }

    val first = flankBrush(angle)
    val second = flankBrush(angle + 90f)
    onDrawWithContent {
        drawContent()
        drawOutline(outline = outline, brush = first, style = stroke)
        drawOutline(outline = outline, brush = second, style = stroke)
    }
}

/**
 * A backdrop that is the page, with the bar's own recorded surface faded in on
 * top as the press grows.
 *
 * Why: the selection pill must look like a thicker slice of the *same* glass,
 * not a separate lens hovering over the page. At rest you see the page through
 * it; fully pressed it is the bar's own material, then lensed.
 */
internal class SurfaceFadeBackdrop(
    private val page: Backdrop,
    private val surface: Backdrop,
    private val fade: () -> Float,
) : Backdrop {

    override val isCoordinatesDependent: Boolean
        get() = page.isCoordinatesDependent || surface.isCoordinatesDependent

    private val paint = Paint()

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
    ) {
        with(page) { drawBackdrop(density, coordinates, layerBlock) }
        val alpha = fade().coerceIn(0f, 1f)
        if (alpha <= 0f) return

        // Composite the surface in its own layer so only its alpha is scaled.
        paint.alpha = alpha
        val canvas = drawContext.canvas
        canvas.saveLayer(Rect(0f, 0f, size.width, size.height), paint)
        try {
            with(surface) { drawBackdrop(density, coordinates, layerBlock) }
        } finally {
            canvas.restore()
        }
    }
}

/**
 * Grows the element by re-measuring it, NOT by scaling its layer.
 *
 * This distinction matters for glass: `graphicsLayer { scaleX = … }` scales the
 * *already rendered* node, so the backdrop sample is magnified with it — the
 * refraction zooms instead of staying 1:1 with the content behind the bar. The
 * reference grows its selection slot in layout for exactly this reason.
 *
 * The child is measured at the grown size and centred inside the original
 * bounds, so neighbours do not move.
 */
internal fun Modifier.pressGrow(widthScale: Float, heightScale: Float): Modifier =
    layout { measurable, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        if (w <= 0 || h <= 0) {
            val placeable = measurable.measure(constraints)
            return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
        val grownW = (w * widthScale).roundToInt().coerceAtLeast(1)
        val grownH = (h * heightScale).roundToInt().coerceAtLeast(1)
        val child = measurable.measure(Constraints.fixed(grownW, grownH))
        layout(w, h) {
            child.placeRelative((w - grownW) / 2, (h - grownH) / 2)
        }
    }

