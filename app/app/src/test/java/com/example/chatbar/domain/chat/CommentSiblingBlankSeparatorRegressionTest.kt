package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ChatNarrativeMode
import java.util.Base64
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentSiblingBlankSeparatorRegressionTest {
    private fun checkRun(prefix: (Int) -> String, gap: String, parent: String = "") {
        for (newline in listOf("\n", "\r\n")) for (count in listOf(2, 16, 96)) {
            val notes = List(count) { "<!-- blank-separated synthetic $it -->" }
            val body = (parent + notes.mapIndexed { i, note -> prefix(i) + note }
                .joinToString("\n$gap\n") + "\n\n正文。").replace("\n", newline)
            var scans = 0
            assertEquals(notes, NarrativeHistoryEcho.hiddenHtmlCommentRanges(body) { scans++ }.map(body::substring))
            println("BLANK_SCAN count=$count newline=${newline.length} scans=$scans")
            assertTrue("Blank sibling full scans for count=$count: $scans", scans <= 3)
            assertEquals(body.replace(Regex("<!-- blank-separated synthetic [0-9]+ -->"), ""),
                stripRoleplayHiddenComments(body))
        }
    }

    @Test fun singleBlankSeparatedSiblingsUseBoundedScans() {
        checkRun({ "- " }, "")
        checkRun({ i -> if (i % 2 == 0) "9. " else "10. " }, "")
    }

    @Test fun whitespaceAndMultipleBlankSeparatedSiblingsUseBoundedScans() {
        for (gap in listOf(" \t", "\n", " \t\n\t")) checkRun({ "- " }, gap)
    }

    @Test fun quoteBlankSeparatedSiblingsUseBoundedScans() {
        for (gap in listOf(">", "> ", ">\t", ">\n>"))
            checkRun({ i -> if (i % 2 == 0) "> - " else " > - " }, gap)
        checkRun({ i -> if (i % 2 == 0) ">> - " else "> > - " }, "> >")
    }

    @Test fun nestedBlankSeparatedSiblingsUseBoundedScans() {
        for (gap in listOf("", "  ", "\n"))
            checkRun({ i -> if (i % 2 == 0) "  - " else "   - " }, gap, "- outer\n")
    }

    @Test fun separatorsPreserveActualConsumersAndReplyStates() {
        val opening = "<历史回复 模式=\"聚焦\">"
        val closing = "</历史回复>"
        val bodies = listOf(
            "- <!-- first -->\n\n- <!-- second -->\n\n    code\n\n正文。",
            "> - <!-- first -->\n>\n> - <!-- second -->\n>\n> ```xml\n> $closing\n> ```\n\n正文。",
            "- outer\n  - <!-- first -->\n\n   - <!-- second -->\n\n正文。",
            "-    <!-- first -->\n\n  - <!-- second -->\n\n    code\n\n正文。",
            "> - <!-- first -->\n\n> - <!-- second -->\n\n正文。",
            "> - <!-- first -->\n> >\n> - <!-- second -->\n\n正文。",
            "- <!-- first -->\n\n+ <!-- second -->\n\n正文。",
            "- <!-- first -->\n\n- <!-- second --> visible\n\n正文。",
            "- <!-- first -->\n\n- <!-- ` -->\n\n- <!-- ` -->\n\n正文。",
            "- <!-- first\n  continuation -->\n\n- <!-- second -->\n\n正文。",
            "- <!-- first -->\n\n- \\<!-- escaped -->\n\n正文。",
        )
        val observations = mutableListOf<String>()
        for (newline in listOf("\n", "\r\n")) for (raw in bodies) {
            val body = raw.replace("\n", newline)
            observations += body
            observations += stripRoleplayHiddenComments(body)
            observations += NarrativeHistoryEcho.hiddenHtmlCommentRanges(body).map { it.first to it.last }.toString()
            observations += parseRoleplayTextSegments(body).toString()
            observations += MarkdownCodeFences.blocks(body).toString()
            val response = opening + newline + body + newline + closing
            for ((streaming, interrupted) in listOf(true to false, false to true, false to false)) {
                val cleanup = requestWithNarrativeHistory(ChatNarrativeMode.FOCUS, null)
                assertEquals(body, cleanup.completedBody(response, streaming = streaming, interrupted = interrupted))
                observations += cleanup.completedBody(opening + newline + body + newline + "- <!-- partial",
                    streaming = streaming, interrupted = interrupted)
                val repair = NarrativeHistoryEcho.forFormatRepair("以下是禁止输出的反例：\n$opening\n[正文]\n$closing", "旧正文。")
                assertEquals(body, repair.completedBody(response, streaming = streaming, interrupted = interrupted))
            }
            val preview = requestWithNarrativeHistory(ChatNarrativeMode.FOCUS, null).streamingPreview()
            val initial = opening + newline + body
            assertEquals(body, preview.appendedBody(initial, 0))
            assertEquals(body + "x", preview.appendedBody(initial + "x", initial.length))
        }
        println("COMMENT_BLANK_OBSERVATIONS=" + Base64.getEncoder().encodeToString(
            Json.encodeToString(observations).toByteArray(Charsets.UTF_8)))
    }
}
