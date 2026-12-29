package com.example.chatbar.domain.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoleplayContentSegmentsTest {

    @Test
    fun literalCommentCodeKeepsItsTextAndRawRange() {
        val literal = "`<!-- </历史回复> -->`"
        val visible = "请键入 $literal 作为示例。"
        val raw = "$visible<!-- 旁注 -->"
        val segment = parseRoleplayTextSegments(raw).single()
        assertEquals(visible, segment.displayText)
        assertEquals(visible, raw.substring(segment.start, segment.endExclusive))
    }

    @Test
    fun `speaker markers are stripped from unsplit assistant content`() {
        val content = "<n=\"林雾\"/>旁白\n<n=“另一人”>[对白]()\n＜ｎ＝＂第三人＂／＞结尾"

        assertEquals("旁白\n[对白]()\n结尾", stripRoleplaySpeakerMarkers(content))
    }

    @Test
    fun `full width speaker marker applies to dialogue`() {
        val dialogue = parseRoleplayTextSegments("＜ｎ＝“林雾”＞[第一句]()")
            .single { it.kind == RoleplaySegmentKind.DIALOGUE }

        assertEquals("林雾", dialogue.speakerName)
        assertEquals("[第一句]()", dialogue.displayText)
    }

    @Test
    fun `unmarked dialogue inherits previous speaker marker`() {
        val segments = parseRoleplayTextSegments(
            """
            <n="林雾"/>[第一句]()
            [第二句]()
            """.trimIndent()
        ).filter { it.kind == RoleplaySegmentKind.DIALOGUE }

        assertEquals(listOf("林雾", "林雾"), segments.map { it.speakerName })
        assertEquals("[第二句]()", segments[1].rawText)
    }

    @Test
    fun `speaker marker before narration applies to next dialogue`() {
        val segments = parseRoleplayTextSegments("<n=\"林雾\"/>她看向窗外。[第一句]()")

        assertEquals(listOf(RoleplaySegmentKind.NARRATION, RoleplaySegmentKind.DIALOGUE), segments.map { it.kind })
        assertEquals("她看向窗外。", segments[0].displayText)
        assertEquals("林雾", segments[1].speakerName)
        assertEquals("[第一句]()", segments[1].rawText)
    }

    @Test
    fun `speaker marker inside hidden comment does not apply to next dialogue`() {
        val dialogue = parseRoleplayTextSegments("旁白<!-- <n=\"林雾\"/> -->文字[第一句]()")
            .single { it.kind == RoleplaySegmentKind.DIALOGUE }

        assertNull(dialogue.speakerName)
    }

    @Test
    fun `unmarked thought inherits previous speaker marker after narration`() {
        val segments = parseRoleplayTextSegments(
            """
            <n="林雾"/>[第一句]()
            她停顿了一下。
            『**第二段内心**』
            """.trimIndent()
        )

        val thought = segments.single { it.kind == RoleplaySegmentKind.THOUGHT }
        assertEquals("林雾", thought.speakerName)
        assertEquals("『**第二段内心**』", thought.rawText)
    }

    @Test
    fun `thought without markdown bold markers becomes thought segment`() {
        val thought = parseRoleplayTextSegments("『第二段内心』")
            .single { it.kind == RoleplaySegmentKind.THOUGHT }

        assertEquals("『第二段内心』", thought.rawText)
    }

    @Test
    fun `first unmarked dialogue keeps legacy speaker fallback`() {
        val dialogue = parseRoleplayTextSegments("[第一句]()")
            .single { it.kind == RoleplaySegmentKind.DIALOGUE }

        assertNull(dialogue.speakerName)
    }

    @Test
    fun `dialogue does not require parentheses after closing bracket`() {
        val dialogue = parseRoleplayTextSegments("[第一句]")
            .single { it.kind == RoleplaySegmentKind.DIALOGUE }

        assertEquals("[第一句]", dialogue.rawText)
    }

    @Test
    fun `dialogue keeps optional parenthetical content in same segment`() {
        val dialogue = parseRoleplayTextSegments("[第一句](轻声说)")
            .single { it.kind == RoleplaySegmentKind.DIALOGUE }

        assertEquals("[第一句](轻声说)", dialogue.rawText)
    }

    @Test
    fun `dialogue accepts full width and mixed width markers`() {
        val content = "［全角］（轻声） [半角]（低声) ［混合]()"

        val dialogues = parseRoleplayTextSegments(content)
            .filter { it.kind == RoleplaySegmentKind.DIALOGUE }

        assertEquals(
            listOf("［全角］（轻声）", "[半角]（低声)", "［混合]()"),
            dialogues.map { it.rawText }
        )
        assertEquals(
            dialogues.map { content.substring(it.start, it.endExclusive) },
            dialogues.map { it.rawText }
        )
    }

    @Test
    fun `double corner thought still accepts mixed closing brackets without a speaker`() {
        val markers = listOf(
            "『双书名号』",
            "『混合直角引号｣"
        )

        markers.forEach { marker ->
            val thought = parseRoleplayTextSegments(marker)
                .single { it.kind == RoleplaySegmentKind.THOUGHT }

            assertEquals(marker, thought.rawText)
        }
    }

    @Test
    fun `single corner quotes require a direct nonblank speaker tag`() {
        val invalidPrefixes = listOf(
            "",
            "<n=\"\"/>",
            "<n=\"  \"/>",
            "<n=\"林雾\"/>她写下",
            "<!-- <n=\"林雾\"/> -->",
            "    <n=\"林雾\"/>\n\n"
        )
        for (quote in listOf("「直角引号」", "｢半角直角引号｣")) {
            for (prefix in invalidPrefixes) {
                val segment = parseRoleplayTextSegments(prefix + quote).single()
                assertEquals(RoleplaySegmentKind.NARRATION, segment.kind)
                assertTrue(segment.displayText.endsWith(quote))
            }
            for (prefix in listOf("<n=\"林雾\"/>", "＜ｎ＝“林雾”＞ \n")) {
                val segment = parseRoleplayTextSegments(prefix + quote).single()
                assertEquals(RoleplaySegmentKind.THOUGHT, segment.kind)
                assertEquals("林雾", segment.speakerName)
                assertEquals(quote, segment.displayText)
            }
        }
    }

    @Test
    fun `unmarked single corner quotes stay in narration without consuming later markers`() {
        val segments = parseRoleplayTextSegments("<n=\"林雾\"/>[第一句]()她写下「标题」和｢片名｣。『内心』[第二句]")

        assertEquals(
            listOf(
                RoleplaySegmentKind.DIALOGUE,
                RoleplaySegmentKind.NARRATION,
                RoleplaySegmentKind.THOUGHT,
                RoleplaySegmentKind.DIALOGUE
            ),
            segments.map { it.kind }
        )
        assertEquals("她写下「标题」和｢片名｣。", segments[1].displayText)
        assertEquals("林雾", segments[2].speakerName)
    }

    @Test
    fun `full width image marker is not parsed as dialogue`() {
        val segment = parseRoleplayTextSegments("！［图片］（image.png）").single()

        assertEquals(RoleplaySegmentKind.NARRATION, segment.kind)
    }

    @Test
    fun `empty speaker marker does not replace previous valid inherited speaker`() {
        val dialogues = parseRoleplayTextSegments(
            """
            <n="林雾"/>[第一句]()
            <n=""/>[第二句]()
            [第三句]()
            """.trimIndent()
        ).filter { it.kind == RoleplaySegmentKind.DIALOGUE }

        assertEquals("林雾", dialogues[0].speakerName)
        assertEquals("", dialogues[1].speakerName)
        assertEquals("林雾", dialogues[2].speakerName)
    }
}
