package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ChatMessage
import com.example.chatbar.data.local.entity.MessageFormatRepairNotice
import com.example.chatbar.data.local.entity.MessageFormatRepairNoticeKind
import com.example.chatbar.data.local.entity.MessageRole
import com.example.chatbar.domain.prompt.PromptTemplates
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageFormatRepairPolicyTest {
    @Test
    fun progressiveOverlay_replacesByUnicodeCodePoint() {
        assertEquals("修😀尾", MessageFormatRepairPolicy.progressiveOverlay("原😀尾", "修😀"))
        assertEquals("完整更长", MessageFormatRepairPolicy.progressiveOverlay("原文", "完整更长"))
        assertEquals("原文", MessageFormatRepairPolicy.progressiveOverlay("原文", ""))
    }

    @Test
    fun progressiveOverlay_hidesPossibleUnchangedMarker() {
        val marker = PromptTemplates.MESSAGE_FORMAT_REPAIR_UNCHANGED_MARKER

        assertEquals("原文", MessageFormatRepairPolicy.progressiveOverlay("原文", "[[CHAT"))
        assertEquals("原文", MessageFormatRepairPolicy.progressiveOverlay("原文", "\n$marker"))
        assertEquals("修文", MessageFormatRepairPolicy.progressiveOverlay("原文", "修"))
    }

    @Test
    fun thinkingTags_areStrippedInOverlayAndUnchangedCheck() {
        val marker = PromptTemplates.MESSAGE_FORMAT_REPAIR_UNCHANGED_MARKER

        assertEquals("原文", MessageFormatRepairPolicy.progressiveOverlay("原文", "<thi"))
        assertEquals("原文", MessageFormatRepairPolicy.progressiveOverlay("原文", "<think>正在检查格式..."))
        assertEquals("修文", MessageFormatRepairPolicy.progressiveOverlay("原文", "<think>检查完</think>\n修"))
        assertTrue(MessageFormatRepairPolicy.isUnchangedResult("<think>格式正确</think>\n$marker"))
        assertTrue(MessageFormatRepairPolicy.isUnchangedResult("<thought>ok</thought>$marker"))
        assertEquals("修复正文", MessageFormatRepairPolicy.stripModelThinkingBlocks("<think>推理</think>\n修复正文"))
        assertEquals("", MessageFormatRepairPolicy.stripModelThinkingBlocks("<think>只有思考没有正文</think>"))

        // Body code-fenced <think> and format-card/original-owned <draft> tags must be preserved.
        val fencedBody = "正文\n```xml\n<think>示例</think>\n```"
        assertEquals(fencedBody, MessageFormatRepairPolicy.stripModelThinkingBlocks("<think>内部推理</think>\n$fencedBody"))
        assertEquals(fencedBody, MessageFormatRepairPolicy.progressiveOverlay("旧文", "<think>内部推理</think>\n$fencedBody"))

        val draftOriginal = "<draft>原本保留的草稿</draft>\n正文"
        val protectedTags = MessageFormatRepairPolicy.protectedThinkingTags(draftOriginal, "请保留 <draft>...</draft> 区块")
        assertTrue("draft" in protectedTags)
        assertEquals(
            draftOriginal,
            MessageFormatRepairPolicy.stripModelThinkingBlocks("<think>模型额外思考</think>\n$draftOriginal", protectedTags)
        )
        assertEquals(
            draftOriginal,
            MessageFormatRepairPolicy.progressiveOverlay(draftOriginal, "<think>模型额外思考</think>\n$draftOriginal", protectedTags)
        )
    }

    @Test
    fun preservesActionOptions_allowsTypographyOnlyAndRejectsMeaningOrOrderChanges() {
        assertFalse(
            MessageFormatRepairPolicy.preservesActionOptions(
                originalActions = emptyList(),
                candidateActions = listOf(listOf("去图书馆", "回旅店"))
            )
        )
        assertTrue(
            MessageFormatRepairPolicy.preservesActionOptions(
                originalActions = emptyList(),
                candidateActions = emptyList()
            )
        )
        assertTrue(
            MessageFormatRepairPolicy.preservesActionOptions(
                originalActions = listOf(listOf("**去图书馆查资料**", "**回旅店休息。**")),
                candidateActions = listOf(listOf("去图书馆查资料", "回旅店休息"))
            )
        )
        // Negation, numeric/amount changes, and swapped order must be rejected.
        assertFalse(
            MessageFormatRepairPolicy.preservesActionOptions(
                originalActions = listOf(listOf("打开大门", "回旅店")),
                candidateActions = listOf(listOf("不打开大门", "回旅店"))
            )
        )
        assertFalse(
            MessageFormatRepairPolicy.preservesActionOptions(
                originalActions = listOf(listOf("支付100金币", "回旅店")),
                candidateActions = listOf(listOf("支付900金币", "回旅店"))
            )
        )
        assertFalse(
            MessageFormatRepairPolicy.preservesActionOptions(
                originalActions = listOf(listOf("打开大门", "检查门锁")),
                candidateActions = listOf(listOf("检查门锁", "打开大门"))
            )
        )
        assertFalse(
            MessageFormatRepairPolicy.preservesActionOptions(
                originalActions = listOf(listOf("去图书馆", "回旅店")),
                candidateActions = emptyList()
            )
        )
        assertFalse(
            MessageFormatRepairPolicy.preservesActionOptions(
                originalActions = listOf(listOf("去图书馆", "回旅店", "找向导")),
                candidateActions = listOf(listOf("去图书馆", "回旅店"))
            )
        )
        assertFalse(
            MessageFormatRepairPolicy.preservesActionOptions(
                originalActions = listOf(listOf("去图书馆", "回旅店")),
                candidateActions = listOf(listOf("跳海游泳", "吃火锅"))
            )
        )
    }

    @Test
    fun unchangedResult_requiresExactTrimmedMarker() {
        val marker = PromptTemplates.MESSAGE_FORMAT_REPAIR_UNCHANGED_MARKER

        assertTrue(MessageFormatRepairPolicy.isUnchangedResult(marker))
        assertTrue(MessageFormatRepairPolicy.isUnchangedResult("\n$marker \n"))
        assertFalse(MessageFormatRepairPolicy.isUnchangedResult("$marker\n额外内容"))
        assertFalse(MessageFormatRepairPolicy.isUnchangedResult("原文"))
    }

    @Test
    fun completedRepairNotice_keepsOriginalForNormalLengthRepair() {
        val original = "原始回复"
        val repaired = "错误回复"
        val notice = MessageFormatRepairPolicy.completedRepairNotice(original, repaired)

        assertEquals(MessageFormatRepairNoticeKind.APPLIED, notice.kind)
        assertEquals(original, notice.originalContent)
        assertEquals(repaired, notice.targetContent)

        val updated = MessageFormatRepairPolicy.replaceCurrentDisplayContent(
            message = message().copy(content = original),
            replacement = repaired,
            notice = notice,
            updatedAt = 9
        )
        val restored = MessageFormatRepairPolicy.restoreOriginal(updated, updatedAt = 10)

        assertEquals(original, restored?.displayContent)
        assertEquals(true, restored?.formatRepairNotice?.restored)
    }

    @Test
    fun completedRepairNotice_acceptsLargeLengthChangeAndKeepsOriginal() {
        val notice = MessageFormatRepairPolicy.completedRepairNotice("原始回复很长", "坏")

        assertEquals(MessageFormatRepairNoticeKind.APPLIED, notice.kind)
        assertEquals("原始回复很长", notice.originalContent)
        assertEquals("坏", notice.targetContent)
    }

    @Test
    fun recoverableNotice_keepsRollbackPointAcrossNoOpRepair() {
        val notice = MessageFormatRepairPolicy.completedRepairNotice("原始回复", "修复回复")
        val repaired = message().copy(
            content = "修复回复",
            formatRepairNotice = notice
        )

        assertEquals(notice, MessageFormatRepairPolicy.recoverableNotice(repaired))

        val failed = repaired.copy(
            formatRepairNotice = MessageFormatRepairNotice(
                kind = MessageFormatRepairNoticeKind.ERROR,
                targetContent = repaired.displayContent
            )
        )
        assertNull(MessageFormatRepairPolicy.recoverableNotice(failed))
    }

    @Test
    fun replacementAndRestore_preserveOtherAlternatives() {
        val notice = MessageFormatRepairNotice(
            kind = MessageFormatRepairNoticeKind.STOPPED,
            targetContent = "fixed-b",
            originalContent = "b"
        )
        val updated = MessageFormatRepairPolicy.replaceCurrentDisplayContent(
            message = message().copy(
                content = "b",
                alternatives = listOf("a", "b", "c"),
                currentAlternativeIndex = 1
            ),
            replacement = "fixed-b",
            notice = notice,
            updatedAt = 9
        )

        assertEquals(listOf("a", "fixed-b", "c"), updated.alternatives)
        assertEquals("fixed-b", updated.content)
        assertEquals(notice.copy(versionId = MessageAlternativeVersionPolicy.activeVersionId(updated)), MessageFormatRepairPolicy.applicableNotice(updated))

        val restored = MessageFormatRepairPolicy.restoreOriginal(updated, updatedAt = 10)
        assertEquals(listOf("a", "b", "c"), restored?.alternatives)
        assertEquals("b", restored?.content)
        assertEquals(true, restored?.formatRepairNotice?.restored)
    }

    @Test
    fun noticeIsHiddenWhenAnotherAlternativeIsSelected() {
        val message = message().copy(
            content = "fixed",
            alternatives = listOf("fixed", "other"),
            currentAlternativeIndex = 1,
            formatRepairNotice = MessageFormatRepairNotice(
                kind = MessageFormatRepairNoticeKind.LENGTH_ANOMALY,
                targetContent = "fixed",
                originalContent = "original"
            )
        )

        assertNull(MessageFormatRepairPolicy.applicableNotice(message))
    }

    @Test fun repairWriterPersistsStableVersionIdentityBeforeMessageIdChanges() {
        for (mode in listOf(null, com.example.chatbar.data.local.entity.ChatNarrativeMode.ADVANCE, com.example.chatbar.data.local.entity.ChatNarrativeMode.FOCUS)) for (multi in listOf(false, true)) {
            val original = message().copy(content = "before", alternatives = if (multi) listOf("other", "before") else emptyList(),
                currentAlternativeIndex = if (multi) 1 else 0, narrativeMode = mode)
            val repaired = MessageFormatRepairPolicy.replaceCurrentDisplayContent(original, "after",
                MessageFormatRepairPolicy.completedRepairNotice("before", "after"))
            val identity = MessageAlternativeVersionPolicy.activeVersionId(original)
            assertEquals(original.narrativeMode, repaired.narrativeMode)
            assertEquals(original.alternativeNarrativeModes, repaired.alternativeNarrativeModes)
            assertEquals(identity, repaired.currentAlternativeVersionId)
            assertEquals(if (multi) 2 else 0, repaired.alternativeVersionIds.size)
            val copied = repaired.copy(id = "copied-message")
            assertEquals(identity, MessageAlternativeVersionPolicy.activeVersionId(copied))
            val undone = requireNotNull(MessageFormatRepairPolicy.restoreOriginal(copied))
            assertEquals("before", undone.displayContent)
            assertEquals("after", requireNotNull(MessageFormatRepairPolicy.redoRepair(undone)).displayContent)
        }
    }

    @Test fun unchangedSuccessClearsNoticesWithoutLocalRecovery() {
        for (kind in MessageFormatRepairNoticeKind.values()) {
            val original = message().copy(formatRepairNotice = MessageFormatRepairNotice(kind,
                targetContent = message().content, errorMessage = "previous failure"))
            assertNull(MessageFormatRepairPolicy.afterUnchangedRepair(original).formatRepairNotice)
        }
    }

    @Test fun unchangedSuccessKeepsAppliedAndStoppedUndoPairs() {
        for (kind in listOf(MessageFormatRepairNoticeKind.APPLIED, MessageFormatRepairNoticeKind.STOPPED)) {
            val repaired = MessageFormatRepairPolicy.replaceCurrentDisplayContent(message(), "after",
                MessageFormatRepairNotice(kind, "after", originalContent = message().content))
            val kept = MessageFormatRepairPolicy.afterUnchangedRepair(repaired)
            assertEquals(repaired.formatRepairNotice, kept.formatRepairNotice)
            assertEquals(message().content, MessageFormatRepairPolicy.restoreOriginal(kept)?.displayContent)
        }
    }

    @Test fun unchangedSuccessKeepsRestoredLocalRedoPair() {
        val repaired = MessageFormatRepairPolicy.replaceCurrentDisplayContent(message(), "after",
            MessageFormatRepairPolicy.completedRepairNotice(message().content, "after"))
        val restored = requireNotNull(MessageFormatRepairPolicy.restoreOriginal(repaired))
        val kept = MessageFormatRepairPolicy.afterUnchangedRepair(restored)
        assertEquals(restored.formatRepairNotice, kept.formatRepairNotice)
        assertEquals("after", MessageFormatRepairPolicy.redoRepair(kept)?.displayContent)
    }

    @Test fun unchangedSuccessKeepsValidInactiveRedoWithoutDisplayingItOnTheSibling() {
        val original = MessageAlternativeVersionPolicy.append(message(), "active before", "repair-owner")
        val repaired = MessageFormatRepairPolicy.replaceCurrentDisplayContent(original, "fixed",
            MessageFormatRepairPolicy.completedRepairNotice("active before", "fixed"))
        val undone = requireNotNull(MessageFormatRepairPolicy.restoreOriginal(repaired))
        val sibling = MessageAlternativeVersionPolicy.select(undone, 0)
        assertNull(MessageFormatRepairPolicy.applicableNotice(sibling))
        val kept = MessageFormatRepairPolicy.afterUnchangedRepair(sibling)
        assertEquals(undone.formatRepairNotice, kept.formatRepairNotice)
        val reselected = MessageAlternativeVersionPolicy.select(kept, 1)
        assertEquals("fixed", MessageFormatRepairPolicy.redoRepair(reselected)?.displayContent)
    }

    @Test fun unchangedSuccessRejectsStaleVersionAndEditedText() {
        val repaired = MessageFormatRepairPolicy.replaceCurrentDisplayContent(message(), "after",
            MessageFormatRepairPolicy.completedRepairNotice(message().content, "after"))
        assertNull(MessageFormatRepairPolicy.afterUnchangedRepair(repaired.copy(content = "edited")).formatRepairNotice)
        assertNull(MessageFormatRepairPolicy.afterUnchangedRepair(repaired.copy(
            formatRepairNotice = repaired.formatRepairNotice!!.copy(versionId = "another-version"))).formatRepairNotice)
    }

    @Test fun unchangedSuccessClearsLegacyErrorWhileKeepingItsRecoverableText() {
        val repaired = MessageFormatRepairPolicy.replaceCurrentDisplayContent(message(), "after",
            MessageFormatRepairNotice(MessageFormatRepairNoticeKind.ERROR, "after", originalContent = message().content,
                errorMessage = "legacy partial repair error"))
        val kept = MessageFormatRepairPolicy.afterUnchangedRepair(repaired)
        assertEquals(MessageFormatRepairNoticeKind.APPLIED, kept.formatRepairNotice?.kind)
        assertNull(kept.formatRepairNotice?.errorMessage)
        assertEquals(message().content, MessageFormatRepairPolicy.restoreOriginal(kept)?.displayContent)
    }

    @Test fun repairOfNewAlternativeKeepsEarlierRedoAndRoundTripsByStableVersion() {
        fun repair(message: ChatMessage) = MessageFormatRepairPolicy.replaceCurrentDisplayContent(
            message, "${message.displayContent} fixed",
            MessageFormatRepairPolicy.completedRepairNotice(message.displayContent, "${message.displayContent} fixed")
        )
        val repairedA = repair(message().copy(content = "A"))
        val undoneA = requireNotNull(MessageFormatRepairPolicy.restoreOriginal(repairedA))
        val generatedB = MessageAlternativeVersionPolicy.append(undoneA, "B", "second")
        val repairedB = repair(generatedB)
        val restored = Json.decodeFromString(ChatMessage.serializer(), Json.encodeToString(ChatMessage.serializer(), repairedB))
            .copy(id = "remapped-message-id")
        val first = MessageAlternativeVersionPolicy.select(restored, 0)
        val redoneA = requireNotNull(MessageFormatRepairPolicy.redoRepair(first))
        assertEquals(listOf("A fixed", "B fixed"), redoneA.alternatives)
        val second = MessageAlternativeVersionPolicy.select(redoneA, 1)
        assertEquals("B", MessageFormatRepairPolicy.restoreOriginal(second)?.displayContent)

        val pruned = requireNotNull(MessageAlternativeVersionPolicy.remove(redoneA, "second"))
        assertEquals("A", MessageFormatRepairPolicy.restoreOriginal(pruned)?.displayContent)
        assertTrue(pruned.otherFormatRepairNotices.isEmpty())
        val editedB = MessageAlternativeVersionPolicy.editCurrentContent(restored, "B edited")
        assertNull(MessageFormatRepairPolicy.applicableNotice(editedB))
        assertEquals("A fixed", MessageFormatRepairPolicy.redoRepair(MessageAlternativeVersionPolicy.select(editedB, 0))?.displayContent)
    }

    @Test fun failedRetryKeepsRestoredPairAndLocalRedoClearsAttemptError() {
        val repaired = MessageFormatRepairPolicy.replaceCurrentDisplayContent(message(), "cached repaired",
            MessageFormatRepairPolicy.completedRepairNotice(message().content, "cached repaired"))
        val restored = requireNotNull(MessageFormatRepairPolicy.restoreOriginal(repaired))
        val notice = MessageFormatRepairPolicy.failedAttemptNotice(restored, "retry failed")
        assertEquals(restored.formatRepairNotice!!.copy(errorMessage = "retry failed"), notice)
        val failed = restored.copy(formatRepairNotice = notice)
        val redone = requireNotNull(MessageFormatRepairPolicy.redoRepair(failed))
        assertEquals("cached repaired", redone.displayContent)
        assertNull(redone.formatRepairNotice?.errorMessage)
        assertEquals(restored.currentAlternativeVersionId, redone.currentAlternativeVersionId)
    }

    @Test fun stopWithoutChangedTextPreservesTheSelectedVersionsRecoveryPair() {
        val applied = MessageFormatRepairPolicy.replaceCurrentDisplayContent(
            message(), "repaired",
            MessageFormatRepairPolicy.completedRepairNotice(message().displayContent, "repaired")
        )
        val restored = requireNotNull(MessageFormatRepairPolicy.restoreOriginal(applied))
        assertEquals(applied, MessageFormatRepairPolicy.afterStoppedRepair(applied, applied.displayContent))
        val stopped = MessageFormatRepairPolicy.afterStoppedRepair(restored, restored.displayContent)
        assertEquals(restored, stopped)
        assertEquals("repaired", MessageFormatRepairPolicy.redoRepair(stopped)?.displayContent)
        val partial = MessageFormatRepairPolicy.afterStoppedRepair(restored, "a real partial change")
        assertEquals(MessageFormatRepairNoticeKind.STOPPED, MessageFormatRepairPolicy.applicableNotice(partial)?.kind)
        assertEquals(restored.displayContent, MessageFormatRepairPolicy.restoreOriginal(partial)?.displayContent)
    }

    @Test fun failedRetryKeepsAppliedUndoPairAndRestoreClearsAttemptError() {
        val repaired = MessageFormatRepairPolicy.replaceCurrentDisplayContent(message(), "cached repaired",
            MessageFormatRepairPolicy.completedRepairNotice(message().content, "cached repaired"))
        val failed = repaired.copy(formatRepairNotice = MessageFormatRepairPolicy.failedAttemptNotice(repaired, "retry failed"))
        val restored = requireNotNull(MessageFormatRepairPolicy.restoreOriginal(failed))
        assertEquals(message().content, restored.displayContent)
        assertNull(restored.formatRepairNotice?.errorMessage)
        assertEquals("cached repaired", MessageFormatRepairPolicy.redoRepair(restored)?.displayContent)
    }

    @Test fun failedRetryNeverKeepsStaleVersionOrEditedRecoveryPair() {
        val repaired = MessageFormatRepairPolicy.replaceCurrentDisplayContent(message(), "cached repaired",
            MessageFormatRepairPolicy.completedRepairNotice(message().content, "cached repaired"))
        for (changed in listOf(repaired.copy(content = "manual edit"), repaired.copy(
            formatRepairNotice = repaired.formatRepairNotice!!.copy(versionId = "another-version")))) {
            val notice = MessageFormatRepairPolicy.failedAttemptNotice(changed, "retry failed")
            assertEquals(MessageFormatRepairNoticeKind.ERROR, notice.kind)
            assertNull(notice.originalContent)
            assertFalse(notice.restored)
            assertEquals(changed.displayContent, notice.targetContent)
            assertEquals(MessageAlternativeVersionPolicy.activeVersionId(changed), notice.versionId)
        }
    }

    @Test fun actionOptionComparisonPreservesArithmeticOperatorsAndRejectsInventedMenus() {
        // Arithmetic `*` must not be stripped globally into a different amount.
        assertFalse(
            MessageFormatRepairPolicy.preservesActionOptions(
                originalActions = listOf(listOf("支付2*100金币", "离开商店")),
                candidateActions = listOf(listOf("支付2100金币", "离开商店"))
            )
        )
        assertFalse(
            MessageFormatRepairPolicy.preservesActionOptions(
                originalActions = listOf(listOf("支付2*100*3金币", "离开商店")),
                candidateActions = listOf(listOf("支付21003金币", "离开商店"))
            )
        )
        // Paired Markdown emphasis and inline code remain allowed typographical differences.
        assertTrue(
            MessageFormatRepairPolicy.preservesActionOptions(
                originalActions = listOf(listOf("支付2*100金币", "查看状态栏", "去图书馆")),
                candidateActions = listOf(listOf("**支付2*100金币**", "查看`状态栏`", "*去图书馆*"))
            )
        )

        // When the original message had no menu, invented menus are rejected.
        val plainOriginal = "【林青】我们走吧。\n【旁白】雨越下越大。"
        assertTrue(RoleplayActionOptionsPolicy.recoverableActionOptionBlocks(plainOriginal, null).isEmpty())
        assertFalse(
            MessageFormatRepairPolicy.preservesActionOptions(
                originalActions = emptyList(),
                candidateActions = listOf(listOf("冲进雨中", "回屋避雨"))
            )
        )
        assertTrue(
            MessageFormatRepairPolicy.preservesActionOptions(
                originalActions = emptyList(),
                candidateActions = emptyList()
            )
        )

        // Malformed skipped-number menu extracts recognizable options: fixing structure passes,
        // while replacing options with unrelated items (e.g. 1. 跳海 / 2. 离开 / 3. 投降) is rejected.
        val malformed = "剧情正文。\n---\n行动选项\n1. 打开大门\n3. 原地等待\n---"
        assertTrue(RoleplayActionOptionsPolicy.blocksBeforeRepair(malformed, null).isEmpty())
        val recoveredMalformed = RoleplayActionOptionsPolicy.recoverableActionOptionBlocks(malformed, null)
        assertEquals(listOf(listOf("打开大门", "原地等待")), recoveredMalformed)
        assertTrue(
            MessageFormatRepairPolicy.preservesActionOptions(
                originalActions = recoveredMalformed,
                candidateActions = listOf(listOf("打开大门", "原地等待"))
            )
        )
        assertFalse(
            MessageFormatRepairPolicy.preservesActionOptions(
                originalActions = recoveredMalformed,
                candidateActions = listOf(listOf("跳海", "离开", "投降"))
            )
        )
        assertFalse(
            MessageFormatRepairPolicy.preservesActionOptions(
                originalActions = recoveredMalformed,
                candidateActions = listOf(listOf("跳海", "离开"))
            )
        )

        // Stop path with missing closing line: completing the trailing block enforces original option preservation.
        val unclosedOriginal = "剧情正文。\n---\n行动选项\n1. 支付2*100金币\n2. 原地等待"
        val repairInput = RoleplayActionOptionsPolicy.completeTrailingBlock(unclosedOriginal, null)
        val originalActions = RoleplayActionOptionsPolicy.blocksBeforeRepair(repairInput, null)
            .map { b -> b.options.map { it.text } }
        assertEquals(listOf(listOf("支付2*100金币", "原地等待")), originalActions)
        val alteredStopped = "剧情正文。\n---\n行动选项\n1. 支付2100金币\n2. 原地等待"
        val alteredStoppedActions = RoleplayActionOptionsPolicy.blocksBeforeRepair(
            RoleplayActionOptionsPolicy.completeTrailingBlock(alteredStopped, null), null
        ).map { b -> b.options.map { it.text } }
        assertFalse(
            MessageFormatRepairPolicy.preservesActionOptions(
                originalActions = originalActions,
                candidateActions = alteredStoppedActions
            )
        )
    }

    @Test fun adjustPartLengthsForStrippedPrefixKeepsValidSeparators() {
        val raw = "<think>分析</think>修复正文\n回显提示"
        val split = MessageFormatRepairPolicy.splitLeadingThinkingStream(raw, finished = true)
        assertEquals("修复正文\n回显提示", split.visibleText)
        val adjusted = MessageFormatRepairPolicy.adjustPartLengthsForStrippedPrefix(
            rawText = raw,
            partLengths = listOf("<think>分析</think>修复正文".length, "回显提示".length),
            strippedPrefixLength = split.visibleStartOffset
        )
        assertEquals(listOf("修复正文".length, "回显提示".length), adjusted)

        val strippedParts = MessageFormatRepairPolicy.stripLeadingThinkingFromMultipartParts(
            listOf("<think>分析</think>", "修复正文", "回显提示")
        )
        assertEquals(listOf("修复正文", "回显提示"), strippedParts)
    }

    @Test fun completedRepairRejectsStandaloneRefusalAfterEchoCleanupAndPreservesUndoRedo() {
        val originalText = "【林青】我们按计划出发。"
        val priorOriginal = "林青：我们按计划出发。"
        val priorRepaired = MessageFormatRepairPolicy.replaceCurrentDisplayContent(
            message = message().copy(content = priorOriginal),
            replacement = originalText,
            notice = MessageFormatRepairPolicy.completedRepairNotice(priorOriginal, originalText)
        )
        // Undo once so redo history is active, or keep applied notice so undo history is active.
        val undonePrior = MessageFormatRepairPolicy.restoreOriginal(priorRepaired)!!
        val prepared = MessageFormatRepairService.PreparedRequest(
            originalContent = originalText,
            renderedFormatCard = "请使用【角色】对话格式",
            renderedSegmentedBubbleFormat = null
        )
        val echo = prepared.historyCleanup()
        val part0 = "<think>检查</think>抱歉，我无法完成这个请求。"
        val part1 = prepared.systemPrompt
        val combined = "$part0\n$part1"
        val cleaned = echo.completedBody(combined, partLengths = listOf(part0.length, part1.length))

        for (target in listOf(priorRepaired, undonePrior)) {
            val contentBefore = target.displayContent
            val error = runCatching {
                MessageFormatRepairPolicy.resolveCompletedRepairMessage(
                    message = target,
                    originalContent = contentBefore,
                    repairInput = contentBefore,
                    optionsFormat = null,
                    cleanedOutput = cleaned,
                    protectedTags = prepared.protectedThinkingTags,
                    originalActions = emptyList(),
                    originalValidLabels = null,
                    sawDone = true
                )
            }.exceptionOrNull()
            assertNotNull("Standalone refusal after echo cleanup must be rejected", error)

            val failed = MessageFormatRepairPolicy.updateCurrentNotice(
                target,
                MessageFormatRepairPolicy.failedAttemptNotice(target, error!!.message ?: "格式修复失败")
            )
            assertEquals(contentBefore, failed.displayContent)
            assertEquals(priorOriginal, failed.formatRepairNotice?.originalContent)
            assertEquals(originalText, failed.formatRepairNotice?.targetContent)
            if (target == priorRepaired) {
                assertNotNull("Undo recovery must remain intact", MessageFormatRepairPolicy.restoreOriginal(failed))
            } else {
                assertNotNull("Redo recovery must remain intact", MessageFormatRepairPolicy.redoRepair(failed))
            }
        }
    }

    @Test fun repairPreservesValidActionOptionLabelsWhileAllowingBrokenNumberingRepair() {
        val numberedOriginal = "剧情正文。\n---\n行动选项\n1. 查地图\n2. 问守卫\n---"
        val originalMsg = message().copy(content = numberedOriginal)
        val originalValidBlocks = RoleplayActionOptionsPolicy.blocksBeforeRepair(numberedOriginal, null)
        val originalActions = originalValidBlocks.map { b -> b.options.map { it.text } }
        val originalLabels = originalValidBlocks.map { b -> b.options.map { it.label } }

        val rewrittenToLetters = "【旁白】剧情正文。\n---\n行动选项\nA) 查地图\nB) 问守卫\n---"
        // Completion path must reject relabeling 1./2. -> A)/B) so user choice "2" still resolves.
        val completeErr = runCatching {
            MessageFormatRepairPolicy.resolveCompletedRepairMessage(
                message = originalMsg,
                originalContent = numberedOriginal,
                repairInput = numberedOriginal,
                optionsFormat = null,
                cleanedOutput = rewrittenToLetters,
                protectedTags = emptySet(),
                originalActions = originalActions,
                originalValidLabels = originalLabels,
                sawDone = true
            )
        }.exceptionOrNull()
        assertNotNull(completeErr)
        assertEquals("问守卫", RoleplayActionOptionsPolicy.confirmedChoice(originalMsg, "2")?.text)

        // Stop path must also revert when progressive overlay rewrote valid numeric labels to letters.
        val stopped = MessageFormatRepairPolicy.resolveStoppedRepairMessage(
            message = originalMsg,
            originalContent = numberedOriginal,
            optionsFormat = null,
            cleaned = rewrittenToLetters,
            protectedTags = emptySet(),
            originalActions = originalActions,
            originalValidLabels = originalLabels
        )
        assertEquals(numberedOriginal, stopped.displayContent)
        assertEquals("问守卫", RoleplayActionOptionsPolicy.confirmedChoice(stopped, "2")?.text)

        // Same numeric labels with punctuation tweak remain allowed.
        val sameLabelsPunctuation = "【旁白】剧情正文。\n---\n行动选项\n1) 查地图\n2) 问守卫\n---"
        val (keptNumbered, unchanged) = MessageFormatRepairPolicy.resolveCompletedRepairMessage(
            message = originalMsg,
            originalContent = numberedOriginal,
            repairInput = numberedOriginal,
            optionsFormat = null,
            cleanedOutput = sameLabelsPunctuation,
            protectedTags = emptySet(),
            originalActions = originalActions,
            originalValidLabels = originalLabels,
            sawDone = true
        )
        assertFalse(unchanged)
        assertEquals(sameLabelsPunctuation, keptNumbered.displayContent)
        assertEquals("问守卫", RoleplayActionOptionsPolicy.confirmedChoice(keptNumbered, "2")?.text)

        // Broken skipped-number menu (originalValidLabels == null) may still be repaired structurally.
        val brokenOriginal = "剧情正文。\n---\n行动选项\n1. 查地图\n3. 问守卫\n---"
        val brokenMsg = message().copy(content = brokenOriginal)
        val brokenValidBlocks = RoleplayActionOptionsPolicy.blocksBeforeRepair(brokenOriginal, null)
        assertTrue(brokenValidBlocks.isEmpty())
        val brokenRecovered = RoleplayActionOptionsPolicy.recoverableActionOptionBlocks(brokenOriginal, null)
        val (repairedBroken, brokenUnchanged) = MessageFormatRepairPolicy.resolveCompletedRepairMessage(
            message = brokenMsg,
            originalContent = brokenOriginal,
            repairInput = brokenOriginal,
            optionsFormat = null,
            cleanedOutput = rewrittenToLetters,
            protectedTags = emptySet(),
            originalActions = brokenRecovered,
            originalValidLabels = null,
            sawDone = true
        )
        assertFalse(brokenUnchanged)
        assertEquals(rewrittenToLetters, repairedBroken.displayContent)
    }

    @Test fun stoppedRepairRevertsWhenPrefixOverwritesClosingDelimiterAndBreaksValidMenu() {
        val original = "正文。\n---\n行动选项\n1. 查地图\n2. 问守卫\n---"
        val msg = message().copy(content = original)
        val validBlocks = RoleplayActionOptionsPolicy.blocksBeforeRepair(original, null)
        val originalActions = validBlocks.map { b -> b.options.map { it.text } }
        val originalLabels = validBlocks.map { b -> b.options.map { it.label } }

        // Adding "【旁白】" makes the partial prefix at least as long as original before the closing "---" arrives.
        val partialWithoutClosing = "【旁白】正文。\n---\n行动选项\n1. 查地图\n2. 问守卫"
        assertTrue(partialWithoutClosing.length >= original.length)
        assertTrue(RoleplayActionOptionsPolicy.blocks(partialWithoutClosing, null).isEmpty())

        val stopped = MessageFormatRepairPolicy.resolveStoppedRepairMessage(
            message = msg,
            originalContent = original,
            optionsFormat = null,
            cleaned = partialWithoutClosing,
            protectedTags = emptySet(),
            originalActions = originalActions,
            originalValidLabels = originalLabels
        )
        assertEquals(original, stopped.displayContent)
        assertEquals("问守卫", RoleplayActionOptionsPolicy.confirmedChoice(stopped, "2")?.text)
    }

    @Test fun strippingLeadingThinkingPreservesIndentedCodeAndNextToolPartWhitespaceAcrossAllPaths() {
        val indentedCode = "    val x = 1\n    val y = 2"
        val withThinking = "<think>检查</think>\n\n$indentedCode"

        // 1. Preview path (including chunked streaming where 4 spaces arrive before code text)
        val partialHolding = MessageFormatRepairPolicy.splitLeadingThinkingStream(
            accumulated = "<think>检查</think>\n\n    ",
            finished = false
        )
        assertTrue(partialHolding.holdingUncertainPrefix)
        assertEquals("", partialHolding.visibleText)
        assertEquals(indentedCode, MessageFormatRepairPolicy.progressiveOverlay("旧内容", withThinking))

        // 2. Stop path
        val msg = message().copy(content = "旧内容")
        val stopped = MessageFormatRepairPolicy.resolveStoppedRepairMessage(
            message = msg,
            originalContent = "旧内容",
            optionsFormat = null,
            cleaned = withThinking,
            protectedTags = emptySet(),
            originalActions = emptyList(),
            originalValidLabels = null
        )
        assertEquals(indentedCode, stopped.displayContent)

        // 3. Completion path
        val (completed, unchanged) = MessageFormatRepairPolicy.resolveCompletedRepairMessage(
            message = msg,
            originalContent = "旧内容",
            repairInput = "旧内容",
            optionsFormat = null,
            cleanedOutput = withThinking,
            protectedTags = emptySet(),
            originalActions = emptyList(),
            originalValidLabels = null,
            sawDone = true
        )
        assertFalse(unchanged)
        assertEquals(indentedCode, completed.displayContent)

        // 4. Multipart tool reply: next part carries its own leading blank line + 4-space indentation
        val nextPartWithLeadingNewline = "\n    val x = 1\n    val y = 2"
        val strippedParts = MessageFormatRepairPolicy.stripLeadingThinkingFromMultipartParts(
            listOf("<think>检查</think>", nextPartWithLeadingNewline)
        )
        assertEquals(listOf(nextPartWithLeadingNewline), strippedParts)

        // 5. Same-line consecutive thinking blocks are both stripped (not mistaken for 4-space indented code),
        //    while a genuinely 4-space indented code line containing <think> remains untouched.
        val sameLineOnlyThinking = MessageFormatRepairPolicy.splitLeadingThinkingStream(
            accumulated = "<think>分析</think><cot>核对</cot>",
            finished = true
        )
        assertEquals("", sameLineOnlyThinking.visibleText)
        assertTrue(sameLineOnlyThinking.sawThinkingContent)

        val splitSecondPartial = MessageFormatRepairPolicy.splitLeadingThinkingStream(
            accumulated = "<think>分析</think><c",
            finished = false
        )
        assertTrue(splitSecondPartial.holdingUncertainPrefix)
        assertEquals("", splitSecondPartial.visibleText)
        assertEquals(
            "最终正文",
            MessageFormatRepairPolicy.stripModelThinkingBlocks("<think>分析</think><cot>核对</cot>最终正文")
        )
        assertEquals(
            "    <think>缩进代码</think>",
            MessageFormatRepairPolicy.stripModelThinkingBlocks("<think>分析</think>\n\n    <think>缩进代码</think>")
        )
    }

    @Test fun stoppedRepairUsesStrictBlocksForStrictlyValidCustomMenuHeading() {
        val customFormat = com.example.chatbar.data.local.entity.ActionOptionsFormat(
            opening = "---",
            heading = "下一步",
            closing = "---"
        )
        val original = "正文。\n---\n下一步\n1. 查地图\n2. 问守卫\n---"
        val msg = message().copy(content = original, actionOptionsFormat = customFormat)
        val validBlocks = RoleplayActionOptionsPolicy.blocks(original, customFormat)
        assertEquals(1, validBlocks.size)
        val originalActions = validBlocks.map { b -> b.options.map { it.text } }
        val originalLabels = validBlocks.map { b -> b.options.map { it.label } }

        // Model introduced a 1-char typo in the heading and user pressed Stop before the options were rewritten.
        val typoHeadingPrefix = "正文。\n---\n下壹步"
        val stopped = MessageFormatRepairPolicy.resolveStoppedRepairMessage(
            message = msg,
            originalContent = original,
            optionsFormat = customFormat,
            cleaned = typoHeadingPrefix,
            protectedTags = emptySet(),
            originalActions = originalActions,
            originalValidLabels = originalLabels
        )
        assertEquals(original, stopped.displayContent)
        assertEquals("问守卫", RoleplayActionOptionsPolicy.confirmedChoice(stopped, "2")?.text)
    }

    private fun message() = ChatMessage(
        id = "m",
        sessionId = "s",
        role = MessageRole.ASSISTANT,
        content = "text",
        createdAt = 1,
        updatedAt = 1
    )
}
