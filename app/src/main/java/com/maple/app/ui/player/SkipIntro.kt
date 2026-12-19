package com.maple.app.ui.player

import androidx.annotation.StringRes
import com.maple.app.R
import com.maple.app.data.Anime
import com.maple.app.data.Episode
import com.maple.app.data.OpMark
import com.maple.app.data.SeasonEntry

sealed interface SkipAction {
    val targetMs: Long

    /** Inside a marked opening: jump to its end. */
    data class SkipOp(override val targetMs: Long) : SkipAction

    /** No mark yet: a generic jump that clears most openings. */
    data class JumpAhead(override val targetMs: Long) : SkipAction
}

private const val JUMP_MS = 85_000L
private const val JUMP_FROM_MS = 5_000L
private const val JUMP_UNTIL_MS = 180_000L
private const val GUESSED_OP_MS = 90_000L

/** [jumpAhead] off hides the generic +85s jump; a marked opening still offers "Lewati OP". */
fun skipActionAt(
    positionMs: Long,
    durationMs: Long,
    mark: OpMark?,
    jumpAhead: Boolean = true,
): SkipAction? {
    if (mark != null && mark.isValid) {
        // Leave the last second alone: skipping it is pointless and the button would flash.
        return if (positionMs >= mark.startMs && positionMs < mark.endMs - 1_000) SkipAction.SkipOp(mark.endMs) else null
    }
    if (!jumpAhead) return null
    if (positionMs < JUMP_FROM_MS || positionMs >= JUMP_UNTIL_MS) return null
    val target = positionMs + JUMP_MS
    return if (durationMs <= 0 || target < durationMs) SkipAction.JumpAhead(target) else null
}

/** In the small portrait player the centred transport row reaches the bottom-right corner, so the button waits for it to hide. */
fun skipButtonVisible(controlsVisible: Boolean, fullscreen: Boolean, locked: Boolean): Boolean =
    !locked && (fullscreen || !controlsVisible)

/**
 * Auto-skip runs once per episode. [handledEpisodeId] is the episode already skipped, or the one in which the user
 * edited the mark (so marking the start never jumps to a guessed end behind the sheet).
 */
fun shouldAutoSkip(enabled: Boolean, action: SkipAction?, episodeId: String, handledEpisodeId: String?): Boolean =
    enabled && action is SkipAction.SkipOp && handledEpisodeId != episodeId

/** Sets one edge of the mark at [positionMs], keeping the other edge when it still makes sense. */
fun markOp(current: OpMark?, positionMs: Long, isStart: Boolean): OpMark = if (isStart) {
    OpMark(positionMs, current?.endMs?.takeIf { it > positionMs } ?: (positionMs + GUESSED_OP_MS))
} else {
    OpMark(current?.startMs?.takeIf { it < positionMs } ?: (positionMs - GUESSED_OP_MS).coerceAtLeast(0), positionMs)
}

@StringRes
fun skipLabel(action: SkipAction): Int = when (action) {
    is SkipAction.SkipOp -> R.string.watch_skip_op
    is SkipAction.JumpAhead -> R.string.watch_skip_jump
}

/** The next-season card belongs to the end of a finished season, not to the latest episode of one still airing. */
fun offerNextSeason(anime: Anime?, next: Episode?, nextSeason: SeasonEntry?): SeasonEntry? =
    nextSeason?.takeIf { next == null && anime?.isOngoing != true }
