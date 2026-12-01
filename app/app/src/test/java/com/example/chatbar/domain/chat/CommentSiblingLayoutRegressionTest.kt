package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ChatNarrativeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentSiblingLayoutRegressionTest {
    private val widths: List<Pair<String, (Int) -> String>> = listOf(
        "ordered widths" to { i -> if (i % 2 == 0) "9. " else "10. " },
        "quoted widths" to { i -> if (i % 2 == 0) "> 9. " else "> 10.  " },
    )
    private val padding: List<Pair<String, (Int) -> String>> = listOf(
        "bullet padding" to { i -> if (i % 2 == 0) "- " else "-  " },
        "ordered padding" to { i -> if (i % 2 == 0) "1. " else "1.   " },
    )
    private val tabs: List<Pair<String, (Int) -> String>> = listOf(
        "bullet tab" to { _ -> "-\t" },
        "ordered tab" to { _ -> "1.\t" },
        "quoted tab" to { _ -> "> -\t" },
    )
    private val leadingIndent: List<Pair<String, (Int) -> String>> = listOf(
        "sibling leading indent" to { i -> if (i % 2 == 0) "- " else " - " },
    )
    private val quoteLeading: List<Pair<String, (Int) -> String>> = listOf(
        "quote leading space" to { i -> if (i % 2 == 0) "> - " else " > - " },
    )
    private val quoteSpacing: List<Pair<String, (Int) -> String>> = listOf(
        "equivalent nested quotes" to { i -> if (i % 2 == 0) ">> - " else "> > - " },
    )
    private fun verifyCounts(layouts: List<Pair<String, (Int) -> String>>) {
        for (newline in listOf("\n", "\r\n")) {
            for (count in listOf(2, 96)) for ((label, prefix) in layouts) {
                val notes = List(count) { "<!-- synthetic layout $it -->" }
                val raw = notes.mapIndexed { index, note -> prefix(index) + note }.joinToString(newline) +
                    newline + newline + "正文。"
                var scans = 0
                assertEquals(notes, NarrativeHistoryEcho.hiddenHtmlCommentRanges(raw) { scans++ }.map(raw::substring))
                assertTrue("Full scans for $label/$count/${newline.length}: $scans", scans <= 3)
            }
        }
    }
    @Test fun alternatingOrderedWidthsDoNotRestorePerItemFullScans() = verifyCounts(widths)
    @Test fun alternatingLegalPaddingDoesNotRestorePerItemFullScans() = verifyCounts(padding)
    @Test fun actualTabPaddingDoesNotRestorePerItemFullScans() = verifyCounts(tabs)
    @Test fun legalLeadingItemIndentDoesNotRestorePerItemFullScans() = verifyCounts(leadingIndent)
    @Test fun quoteLeadingSpacesDoNotRestorePerItemFullScans() = verifyCounts(quoteLeading)
    @Test fun equivalentNestedQuoteSpacingDoesNotRestorePerItemFullScans() = verifyCounts(quoteSpacing)

    @Test
    fun varyingLayoutsKeepRealCleanupAndPreviewBodyIncludingFollowingCode() {
        val opening = "<历史回复 模式=\"聚焦\">"
        val closing = "</历史回复>"
        for (newline in listOf("\n", "\r\n")) for ((_, prefix) in widths + padding + tabs + leadingIndent + quoteLeading + quoteSpacing) {
            val comments = List(6) { i -> prefix(i) + "<!-- synthetic body $i -->" }.joinToString("\n")
            for (tail in listOf("\n\n正文。", "\n\n    <!-- $closing -->\n    code\n\n正文。",
                "\n\n~~~xml\n$closing\n~~~\n\n正文。")) {
                val body = (comments + tail).replace("\n", newline)
                val response = opening + newline + body + newline + closing
                for ((streaming, interrupted) in listOf(true to false, false to true, false to false)) {
                    val cleanup = requestWithNarrativeHistory(ChatNarrativeMode.FOCUS, null)
                    assertEquals(body, cleanup.completedBody(response, streaming = streaming, interrupted = interrupted))
                }
                val cleanup = requestWithNarrativeHistory(ChatNarrativeMode.FOCUS, null)
                val preview = cleanup.streamingPreview()
                val initial = opening + newline + body
                assertEquals(body, preview.appendedBody(initial, 0))
                assertEquals(body + "x", preview.appendedBody(initial + "x", initial.length))
            }
        }
    }
}
