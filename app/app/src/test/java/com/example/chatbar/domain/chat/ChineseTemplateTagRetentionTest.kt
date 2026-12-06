package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ChatNarrativeMode
import com.example.chatbar.data.local.entity.FormatPromptPosition
import com.example.chatbar.domain.prompt.PromptTemplates
import java.util.Base64
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class ChineseTemplateTagRetentionTest {
    private val commands = listOf("必须", "务必", "请").flatMap { prefix ->
        listOf("${prefix}保留首尾标签", "${prefix}保留以下首尾标签")
    }
    private val story = "新生成的合成正文。"
    private fun pair(mode: ChatNarrativeMode, text: String, nl: String = "\n") =
        "<历史回复 模式=\"${mode.shortLabel}\">${nl}${text}${nl}</历史回复>"
    private fun sample(mode: ChatNarrativeMode, nl: String = "\n") = "```xml${nl}${pair(mode, "[正文]", nl)}${nl}```"
    private fun mandatory(mode: ChatNarrativeMode, command: String, nl: String = "\n") =
        "请严格按照以下固定模板作答，${command}，不要输出代码围栏：${nl}${sample(mode, nl)}"
    private fun formats(mode: ChatNarrativeMode, command: String, nl: String) = listOf(
        mandatory(mode, command, nl),
        "${command}。不要输出代码围栏。${nl}回复样张：${nl}${sample(mode, nl)}",
        "${command}。不要输出代码围栏。${nl}${sample(mode, nl)}",
    )

    @Test fun mandatoryFencedTemplateRecognizesChineseKeepWithoutAdverb() {
        for (mode in ChatNarrativeMode.entries) for (nl in listOf("\n", "\r\n")) for (command in commands) {
            val reply = pair(mode, story, nl)
            assertEquals(command, reply, requestWithNarrativeHistory(mode, mandatory(mode, command, nl)).completedBody(reply))
        }
    }

    @Test fun replySampleRecognizesChineseKeepWithoutAdverb() {
        for (mode in ChatNarrativeMode.entries) for (command in commands) {
            val card = formats(mode, command, "\n")[1]
            assertEquals(command, pair(mode, story), requestWithNarrativeHistory(mode, card).completedBody(pair(mode, story)))
        }
    }

    @Test fun directFencedTemplateRecognizesChineseKeepWithoutAdverb() {
        for (mode in ChatNarrativeMode.entries) for (command in commands) {
            val card = formats(mode, command, "\n")[2]
            assertEquals(command, pair(mode, story), requestWithNarrativeHistory(mode, card).completedBody(pair(mode, story)))
        }
    }

    @Test fun previewStopAndCompletionHonorTheSameChineseDeclaration() {
        for (mode in ChatNarrativeMode.entries) for (command in commands) for (card in formats(mode, command, "\n") + "$command：${pair(mode,"[正文]")}") {
            val reply = pair(mode, story)
            for ((streaming, interrupted) in listOf(true to false, false to true, false to false)) {
                assertEquals(reply, requestWithNarrativeHistory(mode, card).completedBody(reply,
                    streaming = streaming, interrupted = interrupted))
            }
            val preview = requestWithNarrativeHistory(mode, card).streamingPreview()
            val partial = reply.substringBeforeLast("\n</历史回复>")
            assertEquals(partial, preview.appendedBody(partial, 0))
            assertEquals(reply, preview.appendedBody(reply, partial.length))
        }
    }

    @Test fun onlyActuallyDispatchedFormatCanReserveTheChineseTags() {
        val cases = listOf(
            Triple(FormatPromptPosition.START, false, true),
            Triple(FormatPromptPosition.START, true, true),
            Triple(FormatPromptPosition.BOTH, false, true),
            Triple(FormatPromptPosition.BOTH, true, true),
            Triple(FormatPromptPosition.END, false, false),
            Triple(FormatPromptPosition.END, true, true),
        )
        for (mode in ChatNarrativeMode.entries) for (command in commands) for ((position, hasUser, sent) in cases) {
            val cleanup = NarrativeHistoryEcho.forDispatchedRequest(mode, mandatory(mode, command), position, hasUser)
            val previous = "旧合成正文。"
            cleanup.recordHistoryProjection(previous, PromptTemplates.narrativeModeHistoryReply(previous, mode))
            assertEquals("${position} currentUser=${hasUser}", if (sent) pair(mode, story) else story,
                cleanup.completedBody(pair(mode, story)))
        }
    }

    @Test fun formatRepairRetainsTheDeclaredPairInAllReplyStates() {
        for (mode in ChatNarrativeMode.entries) for (command in commands) for (card in formats(mode, command, "\n") + "$command：${pair(mode,"[正文]")}") {
            val reply = pair(mode, story)
            val prohibited = "以下是禁止输出的反例。\n${sample(mode)}"
            val declared = MessageFormatRepairService.PreparedRequest(story, "$prohibited\n\n$card", null)
            val undeclared = MessageFormatRepairService.PreparedRequest(story, prohibited, null)
            for ((streaming, interrupted) in listOf(true to false, false to true, false to false)) {
                assertEquals("declared mode=$mode card=$card streaming=$streaming interrupted=$interrupted",
                    reply, declared.historyCleanup().completedBody("${declared.userPrompt}\n\n$reply",
                    streaming = streaming, interrupted = interrupted))
                assertEquals("no declaration must actually clean mode=$mode streaming=$streaming interrupted=$interrupted",
                    story, undeclared.historyCleanup().completedBody("${undeclared.userPrompt}\n\n$reply",
                    streaming = streaming, interrupted = interrupted))
            }
            assertEquals(reply, declared.historyCleanup().streamingPreview().appendedBody("${declared.userPrompt}\n\n$reply", 0))
            assertEquals(story, undeclared.historyCleanup().streamingPreview().appendedBody("${undeclared.userPrompt}\n\n$reply", 0))
        }
    }

    @Test fun inlineChineseLabelsRetainTheirDeclaredTemplateInAllReplyStates() {
        val clauses = commands + listOf("请逐字保留首尾标签", "请完整保留首尾标签", "务必原样保留以下首尾标签")
        for (mode in ChatNarrativeMode.entries) for (nl in listOf("\n", "\r\n")) for (clause in clauses) {
            val reply = pair(mode, story, nl)
            val compact = pair(mode,"[正文]",nl).replace(nl, "")
            for (template in listOf(pair(mode,"[正文]",nl),compact)) for (label in listOf("$clause：", "$clause:", "**$clause：**", "**$clause**:")) {
                val card = label + template
                for ((streaming,interrupted) in listOf(true to false,false to true,false to false)) {
                    assertEquals("mode=$mode card=$card streaming=$streaming interrupted=$interrupted",reply,
                        requestWithNarrativeHistory(mode,card).completedBody(reply,streaming=streaming,interrupted=interrupted))
                }
                val preview=requestWithNarrativeHistory(mode,card).streamingPreview()
                val partial=reply.substringBeforeLast("$nl</历史回复>")
                assertEquals(partial,preview.appendedBody(partial,0))
                assertEquals(reply,preview.appendedBody(reply,partial.length))
            }
        }
    }

    @Test fun quotedCommentedAndProhibitedInlineLabelsDoNotReserveTheWrapper() {
        for (mode in ChatNarrativeMode.entries) for (clause in commands) {
            val inline="$clause：${pair(mode,"[正文]").replace("\n","")}"
            for (card in listOf(
                "“$inline”", "> $inline", "<!-- $inline -->", "`$inline`", "```text\n$inline\n```",
                "以下是禁止输出的反例。\n$inline", "$inline\n请勿在本轮输出以下任何历史标签。",
                "$clause：<历史回复 模式=\"${mode.shortLabel}\">[正文]",
            )) for ((streaming,interrupted) in listOf(true to false,false to true,false to false)) {
                assertEquals("mode=$mode card=$card streaming=$streaming interrupted=$interrupted",story,
                    requestWithNarrativeHistory(mode,card).completedBody(pair(mode,story),streaming=streaming,interrupted=interrupted))
            }
        }
    }

    @Test fun bareTemplatesKeepTheirExistingLiteralBoundaries() {
        for (mode in ChatNarrativeMode.entries) for (command in commands + "请原样保留首尾标签") {
            val card = "${command}：\n${pair(mode, "[正文]")}"
            val reply = pair(mode, story)
            assertEquals(command, reply, requestWithNarrativeHistory(mode, card).completedBody(reply))
        }
    }

    @Test fun documentationOnlyProhibitionTakesPrecedenceOverChineseTemplateLabels() {
        val documentation = "History documentation only. Do not reproduce this example."
        for (mode in ChatNarrativeMode.entries) {
            val reply = pair(mode, story)
            val taggedSlot = pair(mode, "[正文]")
            val reference = MessageFormatRepairService.PreparedRequest(story, "$documentation\n$taggedSlot", null)
            assertEquals(reply, reference.historyCleanup().completedBody(reply))
            for (label in listOf("必须保留首尾标签：", "务必保留以下首尾标签：", "请逐字保留首尾标签：")) {
                val templates = listOf(
                    label + taggedSlot.replace("\n", ""),
                    "$label\n$taggedSlot",
                    "$label\n${sample(mode)}",
                )
                for (template in templates) {
                    val documentedTemplate = "$documentation\n$template"
                    val cleanup = requestWithNarrativeHistory(mode, documentedTemplate)
                    assertEquals(documentedTemplate, story, cleanup.completedBody(reply))
                    assertEquals(documentedTemplate, story, cleanup.completedBody(reply, interrupted = true))
                    assertEquals(documentedTemplate, story, cleanup.streamingPreview().appendedBody(reply, 0))
                    assertEquals(template, reply, requestWithNarrativeHistory(mode, template).completedBody(reply))

                    val repair = MessageFormatRepairService.PreparedRequest(story, documentedTemplate, null)
                    assertEquals(documentedTemplate, story, repair.historyCleanup().completedBody(reply))
                }
            }
        }
    }

    @Test fun existingAdverbAndEnglishFormsRemainValid() {
        for (mode in ChatNarrativeMode.entries) {
            val existing = listOf("必须逐字保留首尾标签", "务必原样保留以下首尾标签", "请完整保留首尾标签",
                "keep both tags verbatim", "preserve the opening and closing tags exactly as shown")
            for (command in existing) {
                val reply = pair(mode, story)
                assertEquals(command, reply, requestWithNarrativeHistory(mode, mandatory(mode, command)).completedBody(reply))
            }
        }
    }

    @Test fun quotedCommentedAndProhibitedDirectivesRemainExamples() {
        for (mode in ChatNarrativeMode.entries) for (command in commands) {
            val label = mandatory(mode, command).substringBefore('\n')
            val example = sample(mode)
            val cards = listOf("“${label}”\n${example}", "> ${label}\n\n${example}", "<!-- ${label} -->\n${example}",
                "以下是禁止输出的反例。\n${label}\n${example}", "${label}\n${example}\n请勿在本轮输出以下任何历史标签。")
            for (card in cards) for ((streaming, interrupted) in listOf(true to false, false to true, false to false)) {
                assertEquals(card, story, requestWithNarrativeHistory(mode, card).completedBody(pair(mode, story),
                    streaming = streaming, interrupted = interrupted))
            }
        }
    }

    @Test fun ordinaryCleanupWithoutAnOutputDeclarationIsUnchanged() {
        for (mode in ChatNarrativeMode.entries) for (card in listOf<String?>(null, "继续写故事。", "不要在本轮输出以下历史标签。")) {
            assertEquals(story, requestWithNarrativeHistory(mode, card).completedBody(pair(mode, story)))
        }
    }

    @Test fun weakIncompleteAndCodeExamplesKeepTheirExistingMeaning() {
        val observations = mutableListOf<String>()
        for (mode in ChatNarrativeMode.entries) for (command in commands) {
            val label = mandatory(mode, command).substringBefore('\n')
            for (card in listOf(
                "关于${command}的说明。\n${sample(mode)}",
                "```text\n${label}\n```\n${sample(mode)}",
                "${label}\n```xml\n${pair(mode, "[正文]")}",
                "保留首尾标签。不要输出代码围栏。\n${sample(mode)}",
            )) {
                for ((streaming, interrupted) in listOf(true to false, false to true, false to false)) {
                    val actual = requestWithNarrativeHistory(mode, card).completedBody(pair(mode, story),
                        streaming = streaming, interrupted = interrupted)
                    assertEquals("mode=$mode card=$card streaming=$streaming interrupted=$interrupted",story,actual)
                    observations += actual
                }
            }
        }
        println("CHINESE_KEEP_CONTROL_OBSERVATIONS=" + Base64.getEncoder().encodeToString(
            Json.encodeToString(observations).toByteArray(Charsets.UTF_8)))
    }
}
