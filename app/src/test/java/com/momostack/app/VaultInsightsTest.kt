package com.momostack.app

import com.momostack.app.data.model.LinkItem
import com.momostack.app.data.model.OfflineArchiveStatus
import com.momostack.app.feature.insights.VaultInsights
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VaultInsightsTest {

    private fun link(
        id: String,
        url: String,
        normalizedUrl: String? = null,
        domain: String? = null,
        category: String = "Reading",
        favorite: Boolean = false,
        archived: Boolean = false,
        createdAt: Long = 1_700_000_000_000L,
        pdfStatus: OfflineArchiveStatus = OfflineArchiveStatus.NONE,
        pdfSize: Long = 0L
    ) = LinkItem(
        id = id,
        url = url,
        normalizedUrl = normalizedUrl,
        title = "Item $id",
        domain = domain,
        category = category,
        isFavorite = favorite,
        isArchived = archived,
        createdAt = createdAt,
        offlinePdfStatus = pdfStatus,
        offlinePdfSize = pdfSize
    )

    @Test
    fun computesCountsDuplicatesAndRankings() {
        val items = listOf(
            link("1", "https://example.com/a?utm_source=x",
                normalizedUrl = "https://example.com/a", domain = "example.com",
                favorite = true, createdAt = 1_600_000_000_000L,
                pdfStatus = OfflineArchiveStatus.READY, pdfSize = 2048L),
            // Same normalized URL as item 1: a duplicate group of two.
            link("2", "https://example.com/a",
                normalizedUrl = "https://example.com/a", domain = "example.com"),
            link("3", "https://kotlinlang.org/docs", domain = "kotlinlang.org",
                category = "Development", archived = true,
                createdAt = 1_800_000_000_000L,
                pdfStatus = OfflineArchiveStatus.READY, pdfSize = 1024L),
            // A PDF that is still extracting must not count towards size.
            link("4", "https://example.com/b", domain = "example.com",
                pdfStatus = OfflineArchiveStatus.EXTRACTING, pdfSize = 9999L),
            LinkItem(id = "5", url = "", title = "A note", notes = "hello", category = "Work")
        )

        val insights = VaultInsights.compute(items, screenshotCount = 7)

        assertEquals(5, insights.totalItems)
        assertEquals(4, insights.totalLinks)
        assertEquals(1, insights.totalNotes)
        assertEquals(1, insights.favorites)
        assertEquals(1, insights.archived)
        assertEquals(7, insights.screenshots)
        assertEquals(2, insights.offlinePdfCount)
        assertEquals(3072L, insights.offlinePdfBytes)
        assertEquals(1, insights.duplicateGroupCount)
        assertEquals(2, insights.duplicateItemCount)
        assertEquals(listOf("example.com" to 3, "kotlinlang.org" to 1), insights.topDomains)
        assertEquals("Reading" to 3, insights.topCategories.first())
        assertEquals(1_600_000_000_000L, insights.oldestCreatedAt)
        // The note uses the default createdAt (now), so only check the link bound.
        assertEquals(true, (insights.newestCreatedAt ?: 0L) >= 1_800_000_000_000L)
    }

    @Test
    fun emptyVaultIsAllZeroes() {
        val insights = VaultInsights.compute(emptyList())

        assertEquals(0, insights.totalItems)
        assertEquals(0, insights.totalLinks)
        assertEquals(0, insights.duplicateGroupCount)
        assertEquals(emptyList<Pair<String, Int>>(), insights.topDomains)
        assertNull(insights.oldestCreatedAt)
        assertNull(insights.newestCreatedAt)
    }

    @Test
    fun domainFallsBackToUrlWhenMissing() {
        val items = listOf(link("1", "https://www.theverge.com/tech/story", domain = null))

        val insights = VaultInsights.compute(items)

        assertEquals(listOf("theverge.com" to 1), insights.topDomains)
    }
}
