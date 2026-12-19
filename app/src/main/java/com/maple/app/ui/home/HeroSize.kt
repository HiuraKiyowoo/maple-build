package com.maple.app.ui.home

/**
 * Legacy full-bleed hero height in dp: the 540dp design grows with large font scales so its text and
 * button never get squeezed out. Kept stable for VisualFixesTest; the redesigned home carousel uses
 * [heroCardHeightDp] instead.
 */
fun heroHeightDp(fontScale: Float): Float = 540f + 140f * (fontScale - 1f).coerceAtLeast(0f)

/**
 * M3 Expressive hero card height in dp: the 252dp tonal card (poster + title + actions) grows with
 * large font scales so the title and the Tonton button never get squeezed out.
 */
fun heroCardHeightDp(fontScale: Float): Float = 252f + 150f * (fontScale - 1f).coerceAtLeast(0f)

/**
 * Height of the full-bleed hero: most of the screen but never the whole of it, so the
 * shelf below stays visible as a hint that there is more to scroll. Grows with large
 * font scales because the title and buttons live inside it.
 */
fun heroBleedHeightDp(fontScale: Float, screenHeightDp: Int): Float {
    val base = (screenHeightDp * 0.62f).coerceIn(400f, 560f)
    return base + 120f * (fontScale - 1f).coerceAtLeast(0f)
}
