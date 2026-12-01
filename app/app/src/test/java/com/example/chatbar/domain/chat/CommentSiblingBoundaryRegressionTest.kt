package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ChatNarrativeMode
import java.util.Base64
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentSiblingBoundaryRegressionTest {
    private val opening = "<历史回复 模式=\"聚焦\">"
    private val closing = "</历史回复>"
    private val bodies get() = listOf(
        "- outer\n  - <!-- first -->\n   - <!-- second -->\n  - <!-- third -->\n\n正文。",
        "-   <!-- first -->\n  - <!-- second -->\n\n正文。",
        "-   <!-- first -->\n  - <!-- second -->\n\n    code\n\n正文。",
        "> - <!-- first -->\n>   - <!-- second -->\n> - <!-- third -->\n\n正文。",
        "- first parent\n  > - <!-- first -->\n- second parent\n  > - <!-- second -->\n\n正文。",
        "- <!-- first -->\n- <!-- second -->\n\n    <!-- $closing -->\n    code\n\n正文。",
    )

    @Test
    fun stableNestedSiblingNotesUseBoundedClassifierScans() {
        val notes = List(96) { "<!-- synthetic nested $it -->" }
        val body = "- outer\n" + notes.mapIndexed { index, note ->
            (if (index % 2 == 0) "  - " else "   - ") + note
        }.joinToString("\n") + "\n\n正文。"
        var scans = 0
        assertEquals(notes, NarrativeHistoryEcho.hiddenHtmlCommentRanges(body) { scans++ }.map(body::substring))
        assertTrue("Nested sibling full scans: $scans", scans <= 3)
    }

    @Test
    fun boundaryChangingAndDifferentParentItemsKeepVisibleDataAndReplyStates() {
        val observations = mutableListOf<String>()
        for (newline in listOf("\n", "\r\n")) for (source in bodies) {
            val body = source.replace("\n", newline)
            observations += body
            observations += stripRoleplayHiddenComments(body)
            observations += NarrativeHistoryEcho.hiddenHtmlCommentRanges(body).map { it.first to it.last }.toString()
            observations += parseRoleplayTextSegments(body).toString()
            observations += MarkdownCodeFences.blocks(body).toString()
            for ((streaming, interrupted) in listOf(true to false, false to true, false to false)) {
                val cleanup = requestWithNarrativeHistory(ChatNarrativeMode.FOCUS, null)
                assertEquals(body, cleanup.completedBody(opening + newline + body + newline + closing,
                    streaming = streaming, interrupted = interrupted))
            }
            val preview = requestWithNarrativeHistory(ChatNarrativeMode.FOCUS, null).streamingPreview()
            val initial = opening + newline + body
            assertEquals(body, preview.appendedBody(initial, 0))
            assertEquals(body + "x", preview.appendedBody(initial + "x", initial.length))
        }
        // The old/new harness also compares these real consumer observations byte for byte.
        println("COMMENT_BOUNDARY_OBSERVATION=" + Base64.getEncoder().encodeToString(
            Json.encodeToString(observations).toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun formatRepairKeepsNestedAndBoundaryChangingCommentBodies() {
        val format = "以下是禁止输出的反例：\n$opening\n[正文]\n$closing"
        for (body in bodies) {
            val response = "$opening\n$body\n$closing"
            for ((streaming, interrupted) in listOf(true to false, false to true, false to false)) {
                val repair = NarrativeHistoryEcho.forFormatRepair(format, "旧正文。")
                assertEquals(body, repair.completedBody(response, streaming = streaming, interrupted = interrupted))
            }
            val preview = NarrativeHistoryEcho.forFormatRepair(format, "旧正文。").streamingPreview()
            assertEquals(body, preview.appendedBody(response, 0))
        }
    }
}
