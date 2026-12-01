package com.example.chatbar.domain.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentBlankIndentedSiblingRegressionTest {
    @Test fun blankContinuationEndsEmptyItemBeforeIndentedSibling() {
        for (newline in listOf("\n", "\r\n")) for (gap in listOf("", " \t", "\n")) {
            for (count in listOf(2, 16, 96)) {
                val notes = List(count) { "<!-- indented sibling $it -->" }
                val body = (notes.mapIndexed { i, note ->
                    (if (i % 2 == 0) "-    " else "  -    ") + note
                }.joinToString("\n$gap\n") + "\n\n正文。").replace("\n", newline)
                var scans = 0
                assertEquals(notes, NarrativeHistoryEcho.hiddenHtmlCommentRanges(body) { scans++ }.map(body::substring))
                println("INDENTED_BLANK_SCAN count=$count newline=${newline.length} scans=$scans")
                assertTrue("Blank indent sibling full scans for count=$count: $scans", scans <= 3)
                assertEquals(body.replace(Regex("<!-- indented sibling [0-9]+ -->"), ""),
                    stripRoleplayHiddenComments(body))
            }
        }
    }
}
