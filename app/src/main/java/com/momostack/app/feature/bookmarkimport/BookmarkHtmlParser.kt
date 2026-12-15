package com.momostack.app.feature.bookmarkimport

/**
 * Parser for the Netscape bookmark file format that Chrome, Firefox, Edge and
 * Safari all export ("Export bookmarks" produces an HTML file in this shape):
 *
 * ```
 * <DL><p>
 *   <DT><H3 ADD_DATE="1700000000">Reading</H3>
 *   <DL><p>
 *     <DT><A HREF="https://example.com/article" ADD_DATE="1700000100">An article</A>
 *   </DL><p>
 * </DL>
 * ```
 *
 * Pure Kotlin with no Android dependencies so it can be unit tested on the JVM.
 * Only http/https bookmarks are returned; browser-internal entries
 * (chrome://, place:, javascript:, data:, file:) are counted as skipped.
 */
object BookmarkHtmlParser {

    const val MAX_ENTRIES = 2000

    data class BookmarkEntry(
        val url: String,
        val title: String,
        /** Folder path from outermost to innermost, e.g. ["Bookmarks Bar", "Reading"]. */
        val folderPath: List<String>,
        /** ADD_DATE converted to epoch milliseconds, or null when absent/implausible. */
        val addedAtMillis: Long?
    )

    data class ParseResult(
        val entries: List<BookmarkEntry>,
        /** Entries dropped because the URL was not http/https. */
        val skippedNonHttp: Int,
        /** True when the file held more than [MAX_ENTRIES] usable bookmarks. */
        val truncated: Boolean
    )

    // One pass over the document, in order: folder heading, bookmark, or list close.
    private val TOKEN_REGEX = Regex(
        """<H3\b[^>]*>(.*?)</H3\s*>|<A\b([^>]*)>(.*?)</A\s*>|</DL\s*>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val HREF_REGEX = Regex(
        """HREF\s*=\s*(?:"([^"]*)"|'([^']*)')""",
        RegexOption.IGNORE_CASE
    )
    private val ADD_DATE_REGEX = Regex(
        """ADD_DATE\s*=\s*(?:"(\d+)"|'(\d+)')""",
        RegexOption.IGNORE_CASE
    )
    private val TAG_REGEX = Regex("""<[^>]+>""")
    private val NUMERIC_ENTITY_REGEX = Regex("""&#(x[0-9a-fA-F]+|\d+);""")

    fun parse(html: String, maxEntries: Int = MAX_ENTRIES): ParseResult {
        val entries = mutableListOf<BookmarkEntry>()
        val folderStack = mutableListOf<String>()
        var skippedNonHttp = 0
        var truncated = false

        for (match in TOKEN_REGEX.findAll(html)) {
            val folderName = match.groups[1]?.value
            val anchorAttrs = match.groups[2]?.value
            val anchorText = match.groups[3]?.value

            when {
                folderName != null -> {
                    val name = cleanText(folderName)
                    if (name.isNotBlank()) folderStack.add(name)
                }
                anchorAttrs != null -> {
                    val href = HREF_REGEX.find(anchorAttrs)
                        ?.let { it.groups[1]?.value ?: it.groups[2]?.value }
                        ?.let { decodeEntities(it).trim() }
                        .orEmpty()
                    if (!href.startsWith("http://", ignoreCase = true) &&
                        !href.startsWith("https://", ignoreCase = true)
                    ) {
                        skippedNonHttp++
                        continue
                    }
                    if (entries.size >= maxEntries) {
                        truncated = true
                        continue
                    }
                    val title = cleanText(anchorText.orEmpty())
                        .ifBlank { hostOf(href) ?: href }
                    val addedAt = ADD_DATE_REGEX.find(anchorAttrs)
                        ?.let { it.groups[1]?.value ?: it.groups[2]?.value }
                        ?.toLongOrNull()
                        ?.let { seconds ->
                            val millis = seconds * 1000L
                            // Reject nonsense dates (before 2000 or far in the future).
                            if (millis in 946_684_800_000L..4_102_444_800_000L) millis else null
                        }
                    entries.add(
                        BookmarkEntry(
                            url = href,
                            title = title,
                            folderPath = folderStack.toList(),
                            addedAtMillis = addedAt
                        )
                    )
                }
                else -> {
                    // </DL> closes the innermost folder list.
                    if (folderStack.isNotEmpty()) folderStack.removeAt(folderStack.lastIndex)
                }
            }
        }

        return ParseResult(entries, skippedNonHttp, truncated)
    }

    private fun cleanText(raw: String): String =
        decodeEntities(TAG_REGEX.replace(raw, ""))
            .replace(Regex("""\s+"""), " ")
            .trim()

    private fun hostOf(url: String): String? = try {
        java.net.URI(url).host?.lowercase()?.removePrefix("www.")
    } catch (_: Exception) {
        null
    }

    internal fun decodeEntities(text: String): String {
        if (!text.contains('&')) return text
        val numericDecoded = NUMERIC_ENTITY_REGEX.replace(text) { match ->
            val body = match.groupValues[1]
            val codePoint = if (body.startsWith("x", ignoreCase = true)) {
                body.drop(1).toIntOrNull(16)
            } else {
                body.toIntOrNull()
            }
            if (codePoint != null && codePoint in 1..0x10FFFF) {
                String(Character.toChars(codePoint))
            } else {
                match.value
            }
        }
        return numericDecoded
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            // &amp; last, so "&amp;lt;" stays the literal text "&lt;".
            .replace("&amp;", "&")
    }
}
