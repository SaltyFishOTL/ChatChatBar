package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ChatNarrativeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercises the real Markdown classifier, cleanup, and append preview; no fake scanner. */
class CommentOnlySiblingScanRegressionTest {
    @Test
    fun commentOnlySiblingListsUseABoundedNumberOfFullMarkdownScans() {
        for (count in listOf(2, 96)) {
            for (prefix in listOf("- ", "+ ", "* ", "1. ", "1) ", "> - ", "> > - ")) {
                val notes = List(count) { "<!-- synthetic note $it -->" }
                val raw = notes.joinToString("\n") { prefix + it } + "\n\n正文。"
                var scans = 0
                assertEquals(notes, NarrativeHistoryEcho.hiddenHtmlCommentRanges(raw) { scans++ }.map(raw::substring))
                assertTrue("Full Markdown scans for count=$count prefix=$prefix: $scans", scans <= 3)
            }
        }
    }

    @Test
    fun commentOnlySiblingsPreserveFollowingMarkdownAndLiteralBoundaries() {
        val opening = "<历史回复 模式=\"聚焦\">"
        val closing = "</历史回复>"
        val stories = listOf(
            "- <!-- first -->\n- <!-- second -->\n正文。",
            "1. <!-- first -->\n2. <!-- second -->\n正文。",
            "> - <!-- first -->\n> - <!-- second -->\n\n正文。",
            "- <!-- first -->\n- <!-- second -->\n\n- ~~~xml\n  $closing\n  ~~~\n正文。",
            "- <!-- first -->\n- <!-- second -->\n\n    <!-- $closing -->\n    code\n\n正文。",
            "- <!-- first -->\n- <!-- `code` $closing -->\n正文。",
            "- <!-- first -->\n  <!-- second -->\n正文。",
            "- <!-- first -->\n+ <!-- second -->\n正文。",
            "9. <!-- first -->\n10. <!-- second -->\n正文。",
            "- <!-- first -->\n- <!-- second\n  continuation -->\n\n正文。",
        )
        for (story in stories) {
            for ((streaming, interrupted) in listOf(true to false, false to true, false to false)) {
                val cleanup = requestWithNarrativeHistory(ChatNarrativeMode.FOCUS, null)
                assertEquals(story, cleanup.completedBody("$opening\n$story\n$closing",
                    interrupted = interrupted, streaming = streaming))
            }
        }
    }

    @Test
    fun plainStreamAppendsKeepAllCommentsAndTheNewTail() {
        val opening = "<历史回复 模式=\"聚焦\">"
        val closing = "</历史回复>"
        val body = buildString {
            repeat(96) { append("- <!-- synthetic note ").append(it).append(" -->\n") }
            append("正文。")
        }
        val cleanup = requestWithNarrativeHistory(ChatNarrativeMode.FOCUS, null)
        val preview = cleanup.streamingPreview()
        var response = "$opening\n$body"
        var cleaned = preview.appendedBody(response, 0)
        repeat(32) {
            val previousLength = response.length
            response += "x"
            cleaned = preview.appendedBody(response, previousLength)
        }
        val expected = body + "x".repeat(32)
        assertEquals(expected, cleaned)
        assertEquals(expected, cleanup.completedBody("$response\n$closing"))
    }
}
