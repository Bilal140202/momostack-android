package com.momostack.app.feature.insights

import com.momostack.app.data.model.LinkItem
import com.momostack.app.data.model.OfflineArchiveStatus
import com.momostack.app.util.UrlExtractor

/**
 * Real, computed statistics about the user's own vault. Everything here is
 * derived from items already stored on the device; nothing is estimated and
 * nothing leaves the phone. Pure Kotlin so it can be unit tested on the JVM.
 */
data class VaultInsights(
    val totalItems: Int,
    val totalLinks: Int,
    /** Standalone notes (items with no URL), as opposed to notes attached to a link. */
    val totalNotes: Int,
    val favorites: Int,
    val archived: Int,
    val screenshots: Int,
    val offlinePdfCount: Int,
    val offlinePdfBytes: Long,
    /** How many distinct URLs are saved more than once. */
    val duplicateGroupCount: Int,
    /** How many items sit inside those duplicate groups, in total. */
    val duplicateItemCount: Int,
    val topDomains: List<Pair<String, Int>>,
    val topCategories: List<Pair<String, Int>>,
    val oldestCreatedAt: Long?,
    val newestCreatedAt: Long?
) {
    companion object {
        fun compute(items: List<LinkItem>, screenshotCount: Int = 0): VaultInsights {
            val links = items.filter { it.url.isNotBlank() }
            val notes = items.filter { it.url.isBlank() }

            val duplicateGroups = links
                .groupBy { item ->
                    item.normalizedUrl?.takeIf { it.isNotBlank() } ?: item.url.trim().lowercase()
                }
                .values
                .filter { it.size > 1 }

            val readyPdfs = items.filter {
                it.offlinePdfStatus == OfflineArchiveStatus.READY && it.offlinePdfSize > 0L
            }

            return VaultInsights(
                totalItems = items.size,
                totalLinks = links.size,
                totalNotes = notes.size,
                favorites = items.count { it.isFavorite },
                archived = items.count { it.isArchived },
                screenshots = screenshotCount,
                offlinePdfCount = readyPdfs.size,
                offlinePdfBytes = readyPdfs.sumOf { it.offlinePdfSize },
                duplicateGroupCount = duplicateGroups.size,
                duplicateItemCount = duplicateGroups.sumOf { it.size },
                topDomains = topCounts(
                    links.mapNotNull { it.domain?.takeIf { d -> d.isNotBlank() }
                        ?: UrlExtractor.extractDomain(it.url) }
                ),
                topCategories = topCounts(
                    items.map { it.category }.filter { it.isNotBlank() }
                ),
                oldestCreatedAt = items.minOfOrNull { it.createdAt },
                newestCreatedAt = items.maxOfOrNull { it.createdAt }
            )
        }

        private fun topCounts(values: List<String>, limit: Int = 5): List<Pair<String, Int>> =
            values.groupingBy { it }.eachCount().entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }
                    .thenBy { it.key.lowercase() })
                .take(limit)
                .map { it.key to it.value }
    }
}
