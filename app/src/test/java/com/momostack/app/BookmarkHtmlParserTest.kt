package com.momostack.app

import com.momostack.app.feature.bookmarkimport.BookmarkHtmlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookmarkHtmlParserTest {

    private val chromeExport = """
        <!DOCTYPE NETSCAPE-Bookmark-file-1>
        <META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">
        <TITLE>Bookmarks</TITLE>
        <H1>Bookmarks</H1>
        <DL><p>
            <DT><H3 ADD_DATE="1700000000" LAST_MODIFIED="1700000500">Bookmarks Bar</H3>
            <DL><p>
                <DT><A HREF="https://kotlinlang.org/docs/home.html" ADD_DATE="1700000100">Kotlin &amp; Docs</A>
                <DT><H3 ADD_DATE="1700000200">Reading</H3>
                <DL><p>
                    <DT><A HREF="https://example.com/article?utm_source=newsletter" ADD_DATE="1700000300">An &quot;article&quot;</A>
                    <DT><A HREF="chrome://extensions/">Extensions</A>
                </DL><p>
                <DT><A HREF='https://developer.android.com/jetpack/compose'>Compose</A>
            </DL><p>
            <DT><H3 ADD_DATE="1700000400">Other Bookmarks</H3>
            <DL><p>
                <DT><A HREF="https://news.site/story">Top story</A>
            </DL><p>
        </DL>
    """.trimIndent()

    @Test
    fun parsesChromeExportWithFolders() {
        val result = BookmarkHtmlParser.parse(chromeExport)

        assertEquals(4, result.entries.size)
        assertEquals(1, result.skippedNonHttp)
        assertFalse(result.truncated)

        val kotlin = result.entries[0]
        assertEquals("https://kotlinlang.org/docs/home.html", kotlin.url)
        assertEquals("Kotlin & Docs", kotlin.title)
        assertEquals(listOf("Bookmarks Bar"), kotlin.folderPath)
        assertEquals(1_700_000_100_000L, kotlin.addedAtMillis)

        val article = result.entries[1]
        assertEquals("An \"article\"", article.title)
        assertEquals(listOf("Bookmarks Bar", "Reading"), article.folderPath)

        // After the nested folder closes, later bookmarks are back in the parent.
        val compose = result.entries[2]
        assertEquals(listOf("Bookmarks Bar"), compose.folderPath)
        assertNull(compose.addedAtMillis)

        val story = result.entries[3]
        assertEquals(listOf("Other Bookmarks"), story.folderPath)
    }

    @Test
    fun skipsNonHttpAndFallsBackToHostForEmptyTitle() {
        val html = """
            <DL><p>
                <DT><A HREF="javascript:alert(1)">Bookmarklet</A>
                <DT><A HREF="place:folder=BOOKMARKS_MENU">Firefox place</A>
                <DT><A HREF="https://www.example.org/"></A>
            </DL>
        """.trimIndent()

        val result = BookmarkHtmlParser.parse(html)

        assertEquals(1, result.entries.size)
        assertEquals(2, result.skippedNonHttp)
        assertEquals("example.org", result.entries[0].title)
        assertTrue(result.entries[0].folderPath.isEmpty())
    }

    @Test
    fun decodesNumericEntitiesAndStripsInnerTags() {
        val html = """<DL><p><DT><A HREF="https://example.com/?a=1&amp;b=2">Fish &#38; Chips &#x2014; <b>best</b></A></DL>"""

        val result = BookmarkHtmlParser.parse(html)

        assertEquals(1, result.entries.size)
        assertEquals("https://example.com/?a=1&b=2", result.entries[0].url)
        assertEquals("Fish & Chips — best", result.entries[0].title)
    }

    @Test
    fun capsEntriesAndReportsTruncation() {
        val html = buildString {
            append("<DL><p>")
            repeat(5) { i ->
                append("""<DT><A HREF="https://example.com/$i">Item $i</A>""")
            }
            append("</DL>")
        }

        val result = BookmarkHtmlParser.parse(html, maxEntries = 3)

        assertEquals(3, result.entries.size)
        assertTrue(result.truncated)
    }

    @Test
    fun emptyAndUnrelatedFilesYieldNoEntries() {
        assertTrue(BookmarkHtmlParser.parse("").entries.isEmpty())
        assertTrue(BookmarkHtmlParser.parse("<html><body>Hello</body></html>").entries.isEmpty())
    }
}
