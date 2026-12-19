package com.maple.app.widget

import com.maple.app.data.local.WatchHistoryEntity

/** One row of the "Lanjutkan" widget: the last anime episode touched. */
sealed interface ContinueEntry {
    val key: String
    val title: String
    val imageUrl: String
    val progress: Float
    val updatedAt: Long

    data class Anime(val row: WatchHistoryEntity) : ContinueEntry {
        override val key get() = "a:" + row.animeId
        override val title get() = row.animeTitle
        override val imageUrl get() = row.animePoster.ifBlank { row.animeCover }
        override val progress get() = row.progress
        override val updatedAt get() = row.updatedAt
    }
}

/** Newest first, one row per title, at most [limit]; [watching] is already one row per title. */
fun mergeContinue(watching: List<WatchHistoryEntity>, limit: Int): List<ContinueEntry> =
    watching.map(ContinueEntry::Anime)
        .sortedByDescending { it.updatedAt }
        .distinctBy { it.key }
        .take(limit)
