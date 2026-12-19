/*
 * The liquid-glass bottom bar: a floating capsule of tabs plus a standalone
 * glass search circle, over a backdrop recorded from the page behind it.
 *
 * Ported from the behaviour of cosmictaserdev-creator/Convx's
 * `FloatingTabBar` / `LiquidBottomTabs` (GPL-3.0) — described, not copied.
 * Press physics live in GlassPress.kt, the material in GlassMaterial.kt and
 * GlassSurface.kt, the vendored engine in ui/glass/backdrop.
 *
 * Why it is built from siblings rather than one node:
 *  - the shell and the glyph row are separate, so the surface can deform under
 *    the finger while the icons stay still;
 *  - the selection puck is a sibling of the glass, so its own lens may swell
 *    past the capsule edge without being clipped;
 *  - the puck samples TWO recorded layers: the page (with the bar's surface
 *    faded in on press) and a hidden accent-tinted copy of the glyph row.
 *    Refracting only the page is what makes most homemade bars look like a
 *    blurry disc; the second layer is what makes the icon bend inside the pill.
 */
package com.maple.app.ui.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maple.app.ui.glass.backdrop.Backdrop
import com.maple.app.ui.glass.backdrop.backdrops.layerBackdrop
import com.maple.app.ui.glass.backdrop.backdrops.rememberLayerBackdrop
import com.maple.app.ui.glass.backdrop.drawBackdrop
import com.maple.app.ui.glass.backdrop.effects.blur
import com.maple.app.ui.glass.backdrop.effects.lens
import com.maple.app.ui.glass.backdrop.effects.vibrancy
import com.maple.app.ui.glass.backdrop.highlight.Highlight
import com.maple.app.ui.glass.backdrop.shadow.InnerShadow
import com.maple.app.ui.glass.backdrop.shadow.Shadow
import com.maple.app.ui.navigation.navLabelFontScale
import kotlin.math.roundToInt

private val Capsule = RoundedCornerShape(percent = 50)
private val BarHeight = 56.dp
private val BarGap = 8.dp

/** One cell of the bar. [selectedIcon] is the filled variant drawn while active. */
@Immutable
data class GlassNavItem(
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
)

/**
 * @param backdrop the page recorded behind the bar; null renders the flat
 *   fallback used below Android 12 (and any device where the effect engine is
 *   unavailable), so the bar is never invisible.
 */
@Composable
fun MapleGlassNavBar(
    backdrop: Backdrop?,
    items: List<GlassNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    searchLabel: String,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val selected = selectedIndex.coerceIn(0, items.lastIndex)
    val scope = rememberCoroutineScope()
    val press = remember(scope, items.size) {
        GlassPress(scope, selected.toFloat(), 0f..items.lastIndex.toFloat())
    }
    SideEffect {
        press.onTap = { onSelect(it.coerceIn(0, items.lastIndex)) }
        press.onSettled = { onSelect(it.roundToInt().coerceIn(0, items.lastIndex)) }
    }
    // External selection (tap here, swipe, notification) drives the puck.
    LaunchedEffect(selected) { press.animateToValue(selected.toFloat()) }

    Row(
        modifier = modifier.fillMaxWidth().height(BarHeight),
        horizontalArrangement = Arrangement.spacedBy(BarGap),
    ) {
        NavPill(
            backdrop = backdrop,
            items = items,
            selectedIndex = selected,
            press = press,
            dark = dark,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        SearchCircle(
            backdrop = backdrop,
            dark = dark,
            label = searchLabel,
            onClick = onSearch,
            modifier = Modifier.size(BarHeight),
        )
    }
}

@Composable
private fun NavPill(
    backdrop: Backdrop?,
    items: List<GlassNavItem>,
    selectedIndex: Int,
    press: GlassPress,
    dark: Boolean,
    modifier: Modifier,
) {
    val count = items.size
    val glyph = MaterialTheme.colorScheme.onSurface
    val unselected = glyph.copy(alpha = 0.82f)
    val accent = MaterialTheme.colorScheme.primary
    val lift = if (dark) GlassSpec.BarBaseLiftDark else GlassSpec.BarBaseLiftLight
    val outerRim = if (dark) GlassSpec.OuterRimAlphaDark else GlassSpec.OuterRimAlphaLight

    // Two recording layers, both fed by the bar itself:
    //  - surfaceBackdrop: the bar's own glass, faded into the puck on press;
    //  - tabsBackdrop: the accent-tinted glyphs, refracted inside the puck.
    val tabsBackdrop = rememberLayerBackdrop()
    val surfaceBackdrop = rememberLayerBackdrop()
    val puckBackdrop = remember(backdrop, surfaceBackdrop, press) {
        backdrop?.let { SurfaceFadeBackdrop(it, surfaceBackdrop) { press.pressProgress } }
    }

    BoxWithConstraints(modifier) {
        // Cells sit inside a 4dp inset, and the puck uses the same slot width.
        val slot = ((maxWidth - 8.dp) / count).coerceAtLeast(1.dp)
        val density = LocalDensity.current
        SideEffect { press.pxPerTab = with(density) { slot.toPx() } }

        Box(Modifier.fillMaxSize()) {
            // 0 — the shell. It deforms with the finger; the glyph row below does
            // not. Applying the transform BEFORE the recording means both the
            // on-screen glass and the puck's surface sample share it.
            // The shell does NOT deform. Only the selection pill swells under the finger
            // (see the pressGrow on the puck): a growing capsule also scales the glyphs and
            // drags the whole bar with the finger, which reads as the bar coming loose.
            Box(Modifier.fillMaxSize().layerBackdrop(surfaceBackdrop)) {
                if (backdrop != null) {
                    GlassSurface(
                        backdrop = backdrop,
                        shape = Capsule,
                        lift = lift,
                        outerRimAlpha = outerRim,
                        shade = if (dark) GlassSpec.BarShadeDark else null,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        // Additive finger sheen: part of the material, not the glyphs.
                        Box(Modifier.fillMaxSize().then(press.sheen))
                    }
                } else {
                    FallbackSurface(Capsule, dark, Modifier.fillMaxSize()) {
                        // Same touch light as the glass path: the surface reacts even without a lens.
                        Box(Modifier.fillMaxSize().then(press.sheen))
                    }
                }
            }

            // 1 — visible tabs, clipped so the press zoom stays inside the pill.
            Box(Modifier.fillMaxSize().clip(Capsule)) {
                Row(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = 4.dp)
                        .then(press.modifier),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items.forEachIndexed { index, item ->
                        ChromeTab(
                            item = item,
                            selected = index == selectedIndex,
                            tint = if (index == selectedIndex) accent else unselected,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .semantics {
                                    role = Role.Tab
                                    selected = index == selectedIndex
                                    contentDescription = item.label
                                    onClick {
                                        press.onTap?.invoke(index)
                                        true
                                    }
                                },
                        )
                    }
                }
            }

            // 2 — hidden accent copy of the row. Glyphs only, no surface, so the
            //     tint maps 1:1 onto the icons. alpha(0f) hides it but
            //     layerBackdrop still records it: this is what the puck's second
            //     layer refracts. Composed unconditionally — alpha 0 does not
            //     stop recording.
            Row(
                Modifier
                    .fillMaxSize()
                    .clearAndSetSemantics {}
                    .alpha(0f)
                    .layerBackdrop(tabsBackdrop)
                    .padding(horizontal = 4.dp)
                    .graphicsLayer { colorFilter = ColorFilter.tint(accent) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items.forEachIndexed { index, item ->
                    ChromeTab(
                        item = item,
                        selected = index == selectedIndex,
                        tint = glyph,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            }

            // 3 — the puck, over the labels. Two layers, see SelectionPuck.
            //     Below Android 12 there is no lens to draw and an opaque chip would
            //     hide the icon, so the accent glyph alone marks the selection.
            puckBackdrop?.let { puck -> Box(Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 4.dp)) {
                SelectionPuck(
                    backdrop = puck,
                    tabsBackdrop = tabsBackdrop,
                    pressProgress = press.pressProgress,
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(slot)
                        // Grow in LAYOUT, not with graphicsLayer: a layer scale
                        // would zoom the backdrop sample. Velocity stretch uses the
                        // same numbers as the reference.
                        .pressGrow(
                            widthScale = press.scaleX /
                                (1f - (press.velocity / 10f * 0.75f).coerceIn(-0.2f, 0.2f)),
                            heightScale = press.scaleY *
                                (1f - (press.velocity / 10f * 0.25f).coerceIn(-0.2f, 0.2f)),
                        )
                        .graphicsLayer { translationX = (slot * press.value).toPx() },
                )
            } }
        }
    }
}

/**
 * The selection puck, built from two stacked layers:
 *
 *  A. the glass body — the page, with the bar's own surface faded in by press,
 *     frosted at rest (8dp blur) and optically sharp + lensed while pressed;
 *  B. the bar's accent-tinted glyphs, recorded separately, put through the same
 *     lens — this is what makes the icon bend inside the pill.
 *
 * Layer B is the one people forget. Refracting only the page makes the puck look
 * like a blurry disc; refracting the UI that sits under it is what reads as glass.
 */
@Composable
private fun SelectionPuck(
    backdrop: Backdrop,
    tabsBackdrop: Backdrop,
    pressProgress: Float,
    modifier: Modifier,
) {
    val progress = pressProgress.coerceIn(0f, 1f)

    Box(modifier) {
        // Layer A — the glass body: the page (with the bar's surface faded in
        // as you press), frosted at rest, optically sharp and lensed on press.
        Box(
            Modifier
                .matchParentSize()
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { Capsule },
                    effects = {
                        vibrancy()
                        // Blur fades to zero while the lens grows: frosted at
                        // rest, sharp refraction under the finger.
                        blur(GlassSpec.PuckRestBlur.toPx() * (1f - progress))
                        lens(
                            refractionHeight = GlassSpec.PuckLensHeight.toPx() * progress,
                            refractionAmount = GlassSpec.PuckLensAmount.toPx() * progress,
                            chromaticAberration = true,
                            chromaticAberrationAmount = GlassSpec.PuckAberration,
                        )
                    },
                    highlight = { Highlight.Default.copy(alpha = progress) },
                    shadow = { Shadow(alpha = progress) },
                    innerShadow = {
                        InnerShadow(radius = GlassSpec.PuckInnerShadowRadius * progress, alpha = progress)
                    },
                    onDrawSurface = {
                        // The rest wash clears as the lens takes over; a hint of
                        // shade keeps the glyph beneath readable through glass.
                        drawRect(Color.White.copy(alpha = GlassSpec.PuckRestWash * (1f - progress)))
                        drawRect(Color.Black.copy(alpha = GlassSpec.PuckPressedShade * progress))
                    },
                ),
        )

        // Layer B — the bar's own glyphs, accent-tinted and recorded, refracted
        // by the same lens. This is the layer that makes the icon bend inside
        // the pill; without it the puck is just a blurry disc.
        Box(
            Modifier
                .matchParentSize()
                .drawBackdrop(
                    backdrop = tabsBackdrop,
                    shape = { Capsule },
                    effects = {
                        lens(
                            refractionHeight = GlassSpec.PuckLensHeight.toPx() * progress,
                            refractionAmount = GlassSpec.PuckLensAmount.toPx() * progress,
                            chromaticAberration = true,
                            chromaticAberrationAmount = GlassSpec.PuckAberration,
                        )
                    },
                    highlight = null,
                    shadow = null,
                ),
        )
    }
}

@Composable
private fun ChromeTab(
    item: GlassNavItem,
    selected: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val d = LocalDensity.current
    Column(
        modifier = modifier.padding(vertical = 6.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(if (selected) item.selectedIcon else item.icon, null, tint = tint, modifier = Modifier.size(22.dp))
        CompositionLocalProvider(LocalDensity provides Density(d.density, navLabelFontScale(d.fontScale))) {
            Text(
                text = item.label,
                color = tint,
                fontSize = 10.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SearchCircle(
    backdrop: Backdrop?,
    dark: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val lift = if (dark) GlassSpec.BarBaseLiftDark else GlassSpec.BarBaseLiftLight
    val outerRim = if (dark) GlassSpec.OuterRimAlphaDark else GlassSpec.OuterRimAlphaLight
    val tint = MaterialTheme.colorScheme.onSurface
    val noRipple = remember { MutableInteractionSource() }
    val content: @Composable () -> Unit = {
        Box(
            Modifier
                .fillMaxSize()
                .clip(Capsule)
                .clickable(interactionSource = noRipple, indication = null, onClick = onClick)
                .semantics {
                    role = Role.Button
                    contentDescription = label
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Search, null, tint = tint, modifier = Modifier.size(24.dp))
        }
    }
    if (backdrop != null) {
        GlassSurface(
            backdrop = backdrop,
            shape = Capsule,
            lift = lift,
            outerRimAlpha = outerRim,
            shade = if (dark) GlassSpec.BarShadeDark else null,
            modifier = modifier,
        ) { content() }
    } else {
        FallbackSurface(Capsule, dark, modifier) { content() }
    }
}

/** Flat stand-in for devices without RenderEffect (Android 11 and below). */
@Composable
private fun FallbackSurface(
    shape: androidx.compose.ui.graphics.Shape,
    dark: Boolean,
    modifier: Modifier,
    alpha: Float = 1f,
    content: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier
            .clip(shape)
            .background(colors.surface.copy(alpha = (if (dark) 0.92f else 0.96f) * alpha))
            .border(1.dp, colors.outlineVariant, shape),
    ) { content() }
}
