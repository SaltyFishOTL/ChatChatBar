package com.example.chatbar.domain.image

import java.util.concurrent.atomic.AtomicInteger
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class NovelAiStudioLongPromptTest {
    private val longTags = (1..5_000).joinToString(", ") { "tag$it" }

    @Test fun bufferedTokenizersKeepInlineT5AndQwenCounts() = runTest {
        val t5 = gzipFixture {
            writeBytes("NT51")
            writeInt(3)
            writeInt(0)
            writeInt(1)
            writeInt(1)
            writeFloat(-10f)
            writeInt(0)
            writeInt(-1)
            writeFloat(0f)
            writeInt(0)
            writeInt(0)
        }
        val qwenWithMerges = gzipFixture {
            writeBytes("NQ51")
            writeInt(1)
            val pattern = "[a-z]+|[^a-z]"
            writeInt(pattern.length)
            writeBytes(pattern)
            writeInt(1)
            writeInt(3)
            writeBytes("<x>")
            repeat(256) { writeInt(it) }
            writeInt(1)
            writeInt('a'.code)
            writeInt('b'.code)
            writeInt(256)
        }
        val counter = NovelAiPromptTokenCounter { asset: String ->
            (if ("t5" in asset) t5 else qwenWithMerges).inputStream()
        }
        val simple = NovelAiPromptPlan(baseCaption = "a", characterCaptions = emptyList(), negativePrompt = "b")
        assertEquals(3, counter.countPrepared(simple, NovelAiImageModel.V4_5_FULL).positive)
        assertEquals(3, counter.countPrepared(simple, NovelAiImageModel.V4_5_FULL).negative)
        val withSpecial = simple.copy(baseCaption = "ab<x>cd", negativePrompt = "ab")
        assertEquals(4, counter.countPrepared(withSpecial, NovelAiImageModel.V5_FULL).positive)
        assertEquals(1, counter.countPrepared(withSpecial, NovelAiImageModel.V5_FULL).negative)
    }

    private fun gzipFixture(write: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            DataOutputStream(GZIPOutputStream(bytes)).use(write)
        }.toByteArray()

    @Test fun tokenCountsReuseUnchangedLongFields() = runTest {
        val longCalls = AtomicInteger()
        val counter = NovelAiPromptTokenCounter { text, checkActive ->
            checkActive()
            if (text == longTags) longCalls.incrementAndGet()
            text.length
        }
        val draft = NovelAiStudioDraft(basePrompt = "first", characters = listOf(NovelAiCharacterPromptDraft(prompt = longTags)))
        suspend fun count(value: NovelAiStudioDraft): NovelAiPromptTokenUsage {
            val prepared = NovelAiV5TextPromptPolicy.prepareForRequest(value.toPromptPlan(), value.activeSettings)
            return counter.countPrepared(prepared, value.selectedModel)
        }
        val first = count(draft)
        val second = count(draft.copy(basePrompt = "second"))
        assertEquals(1, longCalls.get())
        assertEquals(first.positive + 1, second.positive)
    }

    @Test fun cancellationStopsObsoleteFieldWithoutCachingPartialCount() = runTest {
        val started = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val counter = NovelAiPromptTokenCounter { text, checkActive ->
            if (text == longTags && calls.incrementAndGet() == 1) {
                started.complete(Unit)
                while (true) checkActive()
            }
            text.length
        }
        val plan = NovelAiPromptPlan(baseCaption = longTags, characterCaptions = emptyList())
        val first = launch(Dispatchers.Default) { counter.countPrepared(plan, NovelAiImageModel.V5_FULL) }
        started.await()
        first.cancelAndJoin()
        assertEquals(longTags.length, counter.countPrepared(plan, NovelAiImageModel.V5_FULL).positive)
        assertEquals(2, calls.get())
    }

    @Test(timeout = 2_000) fun repeatedUnclosedQuotesAreLinearAndDoNotHideValidPairs() {
        assertEquals(listOf("visible"), NovelAiV5TextPromptPolicy.quotedTexts("“word".repeat(12_500) + " \"visible\""))
        assertEquals(emptyList<String>(), NovelAiV5TextPromptPolicy.quotedTexts("'word ".repeat(10_000)))
    }

    @Test fun parserOffsetsAndCursorBoundedCompletionSurviveLongSuffix() {
        val left = "Tag, SoUrCe#blue"
        val text = "$left eyes" + "x".repeat(50_000) + "target#future"
        val fragment = NovelAiTagCompletion.activeFragment(text, left.length)!!
        assertEquals("blue", fragment.query)
        assertEquals(left.length, fragment.replaceEnd)
        val source = "source#blue_eyes, $longTags, target#red_hair"
        val parsed = NovelAiPromptTranslationParser.parse(source, false)
        assertTrue(parsed.size > 4_000)
        assertEquals("blue_eyes", parsed.first().source)
        assertEquals("red_hair", parsed.last().source)
        assertTrue(parsed.all { source.substring(it.start, it.end) == it.source })
    }

    @Test(timeout = 2_000) fun longFoldUsesBoundedSimilarityAndRejectsDifferentText() {
        val folding = NovelAiHistoryFolding
        val near = longTags.replace("tag5000", "tagnew")
        assertTrue(folding.matches(listOf(longTags), listOf(near), NovelAiHistoryFoldType.BASE))
        assertFalse(folding.matches(listOf(longTags), listOf("X".repeat(longTags.length)), NovelAiHistoryFoldType.BASE))
    }

    @Test fun undoBudgetKeepsRecentSnapshotsAndNormalStepLimit() {
        val longHistory = (1..80).map {
            NovelAiStudioDraft(basePrompt = "$it$longTags", contentRevision = it.toLong())
        }.toMutableList()
        trimStudioDraftHistory(longHistory)
        assertTrue(longHistory.size in 3 until 80)
        assertTrue(longHistory.sumOf { it.promptTextLength() * 2 } <= 1024 * 1024)
        assertEquals(80L, longHistory.last().contentRevision)
        val shortHistory = MutableList(95) { NovelAiStudioDraft(basePrompt = "tag", contentRevision = it.toLong()) }
        trimStudioDraftHistory(shortHistory)
        assertEquals(80, shortHistory.size)
        assertEquals(15L, shortHistory.first().contentRevision)
    }
}
