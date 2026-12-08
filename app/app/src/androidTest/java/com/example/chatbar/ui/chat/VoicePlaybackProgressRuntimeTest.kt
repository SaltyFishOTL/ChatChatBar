package com.example.chatbar.ui.chat

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import com.example.chatbar.ChatBarApp
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.domain.chat.MessageAlternativeVersionPolicy
import com.example.chatbar.domain.voice.VoiceGenerationPolicy
import com.example.chatbar.ui.kit.ChatBarTheme
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Actual ChatScreen -> ViewModel -> coordinator -> Media3, with local PCM WAV fixtures only.
 * These tests also compile unchanged against the baseline (no new production APIs referenced).
 */
@OptIn(ExperimentalTestApi::class)
class VoicePlaybackProgressRuntimeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(effectContext = Dispatchers.Main)
    private lateinit var app: ChatBarApp
    private lateinit var session: ChatSession
    private lateinit var card: CharacterCard
    private lateinit var message: ChatMessage
    private lateinit var a: GeneratedVoiceMessage
    private lateinit var b: GeneratedVoiceMessage
    private lateinit var root: File
    private lateinit var audioHashes: List<String>
    private var originalSegmentedSetting: Boolean? = null
    private val store = ViewModelStore()
    private var visible by mutableStateOf(true)
    private lateinit var vm: ChatViewModel
    private val player: ExoPlayer get() = app.voicePlaybackController.javaClass.getDeclaredField("player")
        .apply { isAccessible = true }.get(app.voicePlaybackController) as ExoPlayer

    @Before fun setup() = runBlocking<Unit> {
        app = ApplicationProvider.getApplicationContext()
        withTimeout(30_000) { app.dependenciesReady.first { it } }
        val id = UUID.randomUUID().toString()
        root = File(app.cacheDir, "voice-progress-$id").apply { mkdirs() }
        card = CharacterCard(id = id, name = "Synthetic voice controls", greeting = "Synthetic", createdAt = 1, updatedAt = 1)
        app.characterRepository.save(card)
        session = ChatSession.create(card.id, "Synthetic voice progress")
        app.chatRepository.createSession(session)
        message = app.chatRepository.addMessage(
            ChatMessage.create(session.id, MessageRole.ASSISTANT, "Synthetic voice playback fixture."))
        a = voice("A", 8_000, 1_000, 0)
        b = voice("B", 12_000, 2_000, 1)
        audioHashes = listOf(a, b).map { hash(File(it.audioPath)) }
        app.voiceMessageRepository.save(a)
        app.voiceMessageRepository.save(b)
        vm = withContext(Dispatchers.Main) {
            val factory = object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = ChatViewModel(session.id) as T
            }
            ViewModelProvider(store, factory)[ChatViewModel::class.java]
        }
        compose.setContent { ChatBarTheme { if (visible) ChatScreen(session.id, onBack = {}, viewModel = vm) } }
        compose.waitUntil(30_000) { vm.messages.value.any { it.id == message.id } }
        compose.waitUntil(30_000) { controls("A").fetchSemanticsNodes().isNotEmpty() }
    }

    @After fun cleanup() = runBlocking<Unit> {
        if (!::app.isInitialized) return@runBlocking
        withContext(Dispatchers.Main) { visible = false; app.fishAudioGenerationCoordinator.stopPlayback(); store.clear() }
        originalSegmentedSetting?.let { original ->
            app.settingsRepository.updateAppSettings { it.copy(assistantSegmentedBubblesEnabled = original) }
        }
        if (::session.isInitialized) {
            app.voiceMessageRepository.deleteForSession(session.id)
            app.chatRepository.deleteMessagesForSession(session.id)
            app.chatRepository.deleteSessionRecord(session.id)
        }
        if (::card.isInitialized) app.characterRepository.delete(card.id)
        if (::root.isInitialized) root.listFiles()?.forEach(File::delete).also { root.delete() }
    }

    @Test fun currentRowPausesAtActualPositionAndResumesWithoutRestarting() {
        startA()
        val before = position()
        click("A")
        await { !app.voicePlaybackController.state.value.isPlaying }
        assertEquals(a.id, app.voicePlaybackController.state.value.currentVoiceId)
        val paused = position()
        assertTrue("Pause must retain the actual playhead", paused >= before - 150)
        Thread.sleep(400)
        assertTrue("Paused playhead must remain stationary", kotlin.math.abs(position() - paused) < 100)
        click("A")
        await { app.voicePlaybackController.state.value.isPlaying && position() > paused + 300 }
        assertPreserved()
    }

    @Test fun playingRowShowsDecodedDurationAndRealPositionInsteadOfStoredEstimate() {
        startA()
        compose.onNode(hasText(" / 0:08", substring = true)).assertExists()
        await { position() >= 1_100 }
        val ratio = progress("A").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo].current
        assertTrue("UI progress follows the actual playhead", kotlin.math.abs(ratio - position() / 8_000f) < .1f)
        assertPreserved()
    }

    @Test fun pausedTapSeeksWithoutResuming() {
        startA(); click("A"); await { !app.voicePlaybackController.state.value.isPlaying }
        progress("A").performTouchInput { click(percentOffset(.60f, .5f)) }
        await { position() in 4_400L..5_200L }
        assertFalse(app.voicePlaybackController.state.value.isPlaying)
        assertPreserved()
    }

    @Test fun playingTapSeeksWithoutTogglingPause() {
        startA()
        progress("A").performTouchInput { click(percentOffset(.60f, .5f)) }
        assertTrue("Seek must retain playback intent during buffering", playWhenReady())
        await { position() >= 4_400L && app.voicePlaybackController.state.value.isPlaying }
        val sought = position()
        await { position() > sought + 250L }
    }

    @Test fun pausedAndPlayingDragSeekTheActualPlayer() {
        startA(); click("A"); await { !app.voicePlaybackController.state.value.isPlaying }
        progress("A").performTouchInput { swipe(percentOffset(.1f, .5f), percentOffset(.70f, .5f), 300) }
        await { position() in 5_200L..6_000L }
        assertFalse(app.voicePlaybackController.state.value.isPlaying)
        click("A"); await { app.voicePlaybackController.state.value.isPlaying }
        progress("A").performTouchInput { swipe(percentOffset(.7f, .5f), percentOffset(.25f, .5f), 300) }
        assertTrue("Drag must retain playback intent during buffering", playWhenReady())
        await { position() in 1_800L..3_000L && app.voicePlaybackController.state.value.isPlaying }
        val sought = position()
        await { position() > sought + 250L }
    }

    @Test fun accessibilitySeekWorksPausedAndPlayingAndRejectsNonFiniteValues() {
        startA(); click("A"); await { !app.voicePlaybackController.state.value.isPlaying }
        progress("A").performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(.5f)); assertFalse(it(Float.NaN)) }
        await { position() in 3_700L..4_300L }
        assertFalse(app.voicePlaybackController.state.value.isPlaying)
        click("A"); await { app.voicePlaybackController.state.value.isPlaying }
        progress("A").performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(.25f)) }
        assertTrue("Accessibility seek must retain playback intent during buffering", playWhenReady())
        await { position() in 1_800L..3_000L && app.voicePlaybackController.state.value.isPlaying }
        val sought = position()
        await { position() > sought + 250L }
    }

    @Test fun switchingRecordingDropsOldPositionAndCannotSeekAnInactiveRow() {
        startA()
        progress("A").performSemanticsAction(SemanticsActions.SetProgress) { it(.6f) }
        await { position() >= 4_400 }
        click("B")
        await { app.voicePlaybackController.state.value.currentVoiceId == b.id && app.voicePlaybackController.state.value.isPlaying }
        assertTrue(position() < 2_000)
        assertEquals(12_000L, duration())
        progress("A").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetProgress))
        progress("A").performTouchInput { click(percentOffset(.9f, .5f)) }
        assertEquals(b.id, app.voicePlaybackController.state.value.currentVoiceId)
        assertTrue(position() < 3_000)
        assertPreserved()
    }

    @Test fun queueTransitionCompletionAndReplayUseTheirOwnPositionAndDuration() {
        startA()
        assertEquals(listOf(a.id, b.id), app.voicePlaybackController.state.value.queueVoiceIds)
        progress("A").performSemanticsAction(SemanticsActions.SetProgress) { it(.97f) }
        await { app.voicePlaybackController.state.value.currentVoiceId == b.id && app.voicePlaybackController.state.value.isPlaying }
        assertTrue(position() < 2_000)
        assertEquals(12_000L, duration())
        progress("B").performSemanticsAction(SemanticsActions.SetProgress) { it(.98f) }
        await { app.voicePlaybackController.state.value.currentVoiceId == null }
        progress("B").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetProgress))
        click("B")
        await { app.voicePlaybackController.state.value.currentVoiceId == b.id && app.voicePlaybackController.state.value.isPlaying }
        assertTrue(position() < 2_000)
        assertPreserved()
    }

    @Test fun leavingChatStopsPlaybackAndCannotResumeFromAStaleSeek() {
        startA(); click("A"); await { !app.voicePlaybackController.state.value.isPlaying }
        val seek = progress("A").fetchSemanticsNode().config[SemanticsActions.SetProgress].action!!
        compose.runOnIdle { visible = false }
        await { app.voicePlaybackController.state.value.currentVoiceId == null }
        compose.runOnIdle { seek(.8f) }
        assertNull(app.voicePlaybackController.state.value.currentVoiceId)
        assertPreserved()
    }

    @Test fun explicitStopWhilePausedClearsTheQueueButRetainsStoredAudio() {
        startA(); click("A"); await { !app.voicePlaybackController.state.value.isPlaying }
        compose.onNodeWithContentDescription("停止语音播放").performClick()
        await { app.voicePlaybackController.state.value.currentVoiceId == null }
        assertTrue(app.voicePlaybackController.state.value.queueVoiceIds.isEmpty())
        assertPreserved()
    }

    @Test fun retainedAccessibilityCallbackCannotSeekAReplacementRecording() {
        startA()
        val oldSeek = progress("A").fetchSemanticsNode().config[SemanticsActions.SetProgress].action!!
        click("B")
        await { app.voicePlaybackController.state.value.currentVoiceId == b.id && app.voicePlaybackController.state.value.isPlaying }
        compose.runOnIdle { oldSeek(.9f) }
        assertEquals(b.id, app.voicePlaybackController.state.value.currentVoiceId)
        assertTrue("Stale A callback must not seek B", position() < 3_000)
        assertPreserved()
    }

    @Test fun enqueueAndCurrentRecordingRemovalKeepPausedQueuePaused() = runBlocking<Unit> {
        startA()
        app.voicePlaybackController.removeQueuedVoices(setOf(b.id))
        click("A"); await { !app.voicePlaybackController.state.value.isPlaying }
        val paused = position()
        app.voicePlaybackController.enqueueSequence(listOf(b))
        await { app.voicePlaybackController.state.value.queueVoiceIds == listOf(a.id, b.id) }
        assertFalse(app.voicePlaybackController.state.value.isPlaying)
        assertTrue(kotlin.math.abs(position() - paused) < 100)
        app.voicePlaybackController.removeQueuedVoices(setOf(a.id))
        await { app.voicePlaybackController.state.value.currentVoiceId == b.id && duration() == 12_000L }
        assertFalse(app.voicePlaybackController.state.value.isPlaying)
        assertTrue(position() < 500)
        click("B"); await { app.voicePlaybackController.state.value.isPlaying }
        assertPreserved()
    }

    @Test fun retainedSeekCannotMoveRegeneratedAudioWithTheSameRecordingId() = runBlocking<Unit> {
        startA()
        val oldSeek = progress("A").fetchSemanticsNode().config[SemanticsActions.SetProgress].action!!
        // Regeneration keeps the recording ID but commits a different immutable audio artifact.
        // Use the actual repository replacement/eviction entrance, without paid synthesis.
        val replacement = a.copy(audioPath = b.audioPath, durationMs = b.durationMs,
            byteLength = b.byteLength, updatedAt = a.updatedAt + 10)
        app.voiceMessageRepository.saveForExistingVersion(replacement, replacing = a,
            removeFromPlayback = app.voicePlaybackController::removeQueuedVoices) {
            app.chatRepository.getMessage(message.id, session.id)
        }
        withContext(Dispatchers.Main) { app.fishAudioGenerationCoordinator.stopPlayback() }
        await { app.voicePlaybackController.state.value.currentVoiceId == null }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("0:00 / 0:02").fetchSemanticsNodes().size == 2 }
        click("A")
        await { app.voicePlaybackController.state.value.currentVoiceId == a.id &&
            app.voicePlaybackController.state.value.isPlaying && duration() == 12_000L }
        compose.runOnIdle { oldSeek(.9f) }
        assertTrue("The old audio artifact's seek cannot move its same-ID replacement", position() < 3_000)
        assertEquals(message, app.chatRepository.getMessage(message.id, session.id))
        assertEquals(setOf(replacement, b), app.voiceMessageRepository.listForMessage(session.id, message.id).toSet())
        assertEquals(audioHashes, listOf(a, b).map { hash(File(it.audioPath)) })
    }

    @Test fun nonSegmentedChatKeepsPauseSeekResumeAndStopWired() = runBlocking<Unit> {
        originalSegmentedSetting = app.settingsRepository.getAppSettings().assistantSegmentedBubblesEnabled
        app.settingsRepository.updateAppSettings { it.copy(assistantSegmentedBubblesEnabled = false) }
        await { !vm.assistantSegmentedBubblesEnabled.value }
        startA(); click("A"); await { !app.voicePlaybackController.state.value.isPlaying }
        assertFalse(playWhenReady())
        progress("A").performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(.5f)) }
        await { position() in 3_700L..4_300L }
        assertFalse(playWhenReady())
        val paused = position(); Thread.sleep(300)
        assertTrue(kotlin.math.abs(position() - paused) < 100)
        click("A"); await { app.voicePlaybackController.state.value.isPlaying && position() > paused + 250 }
        compose.onNodeWithContentDescription("停止语音播放").performClick()
        await { app.voicePlaybackController.state.value.currentVoiceId == null }
        assertPreserved()
    }

    @Test fun slantedVerticalMotionCannotSeekPausedRecording() {
        startA(); click("A"); await { !app.voicePlaybackController.state.value.isPlaying }
        progress("A").performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(.5f)) }
        await { position() in 3_700L..4_300L }
        val paused = position()
        progress("A").performTouchInput {
            down(Offset(width * .75f, centerY))
            moveTo(Offset(width * .755f, centerY - 30f), 32)
            moveTo(Offset(width * .76f, centerY - 90f), 32)
            up()
        }
        assertTrue("Vertical intent must not seek paused audio", kotlin.math.abs(position() - paused) < 100)
        assertFalse(playWhenReady()); assertPreserved()
    }

    @Test fun deniedManualStartDrainsReadyLaterBatch() = pendingAdmission("denied-later")
    @Test fun invalidManualTargetDrainsReadyLaterBatch() = pendingAdmission("invalid-later")

    @Test fun pendingAutoPlaySurvivesCurrentPauseAtAdmissionGate() = pendingAdmission("pause")
    @Test fun pendingAutoPlaySurvivesCurrentResumeAtAdmissionGate() = pendingAdmission("resume")
    @Test fun pendingAutoPlayCancelledByStopAtAdmissionGate() = pendingAdmission("stop")
    @Test fun pendingAutoPlayCancelledBySwitchAtAdmissionGate() = pendingAdmission("switch")
    @Test fun pendingAutoPlayCancelledByScreenDepartureAtAdmissionGate() = pendingAdmission("leave")
    @Test fun pendingAutoPlayRejectsStaleRowAtAdmissionGate() = pendingAdmission("stale")
    @Test fun pendingAutoPlayCancelledByDeniedManualStartAtAdmissionGate() = pendingAdmission("denied")
    @Test fun pendingAutoPlayCancelledByInvalidManualTargetAtAdmissionGate() = pendingAdmission("invalid")

    /** B is complete but blocked in actual repository admission, not already in Media3's queue. */
    private fun pendingAdmission(action: String) = runBlocking<Unit> {
        val coordinator = app.fishAudioGenerationCoordinator
        val withLater = action.endsWith("-later")
        val c = if (action == "switch" || withLater) voice("C", 4_000, 4_000, 2).also {
            app.voiceMessageRepository.save(it)
        } else null
        val expectedRows = app.voiceMessageRepository.listForMessage(session.id, message.id)
        val expectedAudio = expectedRows.associate { it.audioPath to hash(File(it.audioPath)) }
        val bStarts = AtomicInteger()
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onMediaItemTransition(item: androidx.media3.common.MediaItem?, reason: Int) {
                if (item?.mediaId == b.id) bStarts.incrementAndGet()
            }
        }
        withContext(Dispatchers.Main) { player.addListener(listener) }
        try {
            coordinator.playFrom(a, listOf(a)).join()
            await { app.voicePlaybackController.state.value.currentVoiceId == a.id &&
                app.voicePlaybackController.state.value.isPlaying && position() >= 500 }
            assertEquals(listOf(a.id), app.voicePlaybackController.state.value.queueVoiceIds)
            if (action == "resume") {
                coordinator.playFrom(a, listOf(a)).join()
                await { app.voicePlaybackController.state.value.isPaused }
            }
            val before = position()
            val batch = "synthetic-pending-${UUID.randomUUID()}"
            val generation = (privateField(coordinator, "foregroundGeneration") as AtomicLong).get()
            assertEquals(session.id, privateField(coordinator, "foregroundSessionId"))
            invokeCoordinatorSuspend("registerAutoPlay", batch, session.id, message.orderKey, generation)
            val laterBatch = "$batch-later"
            if (withLater) invokeCoordinatorSuspend("registerAutoPlay", laterBatch, session.id, message.orderKey + 1, generation)
            val timelineGate = privateField(app.chatRepository, "messageAppendMutex") as Mutex
            val voiceMutex = privateField(app.voiceMessageRepository, "mutex") as Mutex
            val autoMutex = privateField(coordinator, "autoPlayMutex") as Mutex
            @Suppress("UNCHECKED_CAST")
            val pending = privateField(coordinator, "pendingAutoPlay") as Map<String, *>
            coroutineScope {
                timelineGate.lock()
                var gateHeld = true
                val captured = if (action == "stale") b.copy(audioPath = a.audioPath) else b
                val finish = async(Dispatchers.IO) { invokeCoordinatorSuspend("finishAutoPlay", batch, listOf(captured)) }
                try {
                    // The worker owns voice+autoplay locks and is waiting on our timeline lock.
                    // This fences the exact dequeued-but-not-yet-enqueued production window.
                    await { autoMutex.isLocked && voiceMutex.isLocked &&
                        (pending[batch] == null || privateField(pending[batch]!!, "terminal") == true) }
                    assertFalse(app.voicePlaybackController.state.value.queueVoiceIds.contains(b.id))
                    val laterFinish = if (withLater) async(start = CoroutineStart.UNDISPATCHED) {
                        invokeCoordinatorSuspend("finishAutoPlay", laterBatch, listOf(c!!))
                    } else null
                    val oldRequest = (privateField(coordinator, "playbackRequest") as AtomicLong).get()
                    val manual = when (action) {
                        "stop" -> { withContext(Dispatchers.Main) { coordinator.stopPlayback() }; null }
                        "switch" -> withContext(Dispatchers.Main) { coordinator.playFrom(c!!, listOf(c)) }
                        "leave" -> { compose.runOnIdle { visible = false }; null }
                        "denied", "denied-later" -> withContext(Dispatchers.Main) { coordinator.playFrom(a, listOf(a)) { false } }
                        "invalid", "invalid-later" -> withContext(Dispatchers.Main) {
                            val invalid = a.copy(audioPath=b.audioPath)
                            coordinator.playFrom(invalid, listOf(invalid))
                        }
                        else -> withContext(Dispatchers.Main) { coordinator.playFrom(a, listOf(a)) }
                    }
                    await { (privateField(coordinator, "playbackRequest") as AtomicLong).get() > oldRequest }
                    println("VP01_ADMISSION_GATE action=$action pending=${pending.containsKey(batch)} queued=${app.voicePlaybackController.state.value.queueVoiceIds}")
                    timelineGate.unlock(); gateHeld = false
                    withTimeout(15_000) { finish.await(); laterFinish?.await(); manual?.join() }
                    withTimeout(15_000) { while (autoMutex.withLock { pending.containsKey(batch) }) delay(10) }
                    if (action == "denied" || action == "invalid") {
                        val later = "synthetic-later-${UUID.randomUUID()}"
                        invokeCoordinatorSuspend("registerAutoPlay", later, session.id, message.orderKey + 1, generation)
                        invokeCoordinatorSuspend("finishAutoPlay", later, emptyList<GeneratedVoiceMessage>())
                    }
                    withContext(Dispatchers.Main) { /* flush prior player-thread work */ }
                    if (action == "pause" || action == "resume") {
                        assertEquals("The completed auto batch must survive a current-row toggle",
                            listOf(a.id, b.id), app.voicePlaybackController.state.value.queueVoiceIds)
                        assertEquals(a.id, app.voicePlaybackController.state.value.currentVoiceId)
                        assertEquals(action == "pause", app.voicePlaybackController.state.value.isPaused)
                        assertTrue("Toggle must retain A's playhead", position() >= before - 150)
                        assertEquals(0, bStarts.get())
                        if (action == "pause") coordinator.playFrom(a, listOf(a)).join()
                        await { app.voicePlaybackController.state.value.isPlaying }
                        withContext(Dispatchers.Main) { player.seekTo(7_700) }
                        await { app.voicePlaybackController.state.value.currentVoiceId == b.id &&
                            app.voicePlaybackController.state.value.isPlaying }
                        assertEquals("B must start exactly once", 1, bStarts.get())
                        withContext(Dispatchers.Main) { player.seekTo(11_700) }
                        await { app.voicePlaybackController.state.value.currentVoiceId == null }
                        assertEquals(1, bStarts.get())
                    } else {
                        assertFalse("Cancelled or invalid B must not reappear", app.voicePlaybackController.state.value.queueVoiceIds.contains(b.id))
                        assertEquals(0, bStarts.get())
                        if (action == "switch") assertEquals(listOf(c!!.id), app.voicePlaybackController.state.value.queueVoiceIds)
                        if (action == "stop" || action == "leave") assertNull(app.voicePlaybackController.state.value.currentVoiceId)
                        if (action == "stale") assertTrue(app.voicePlaybackController.state.value.isPaused)
                        if (action == "denied" || action == "invalid") assertEquals(a.id, app.voicePlaybackController.state.value.currentVoiceId)
                        if (withLater) {
                            assertEquals("Ready C must be drained after discarding interrupted B", listOf(a.id, c!!.id),
                                app.voicePlaybackController.state.value.queueVoiceIds)
                            assertFalse(pending.containsKey(laterBatch))
                            withContext(Dispatchers.Main) { player.seekTo(7_700) }
                            await { app.voicePlaybackController.state.value.currentVoiceId == c.id &&
                                app.voicePlaybackController.state.value.isPlaying }
                        }
                    }
                } finally {
                    if (gateHeld) timelineGate.unlock()
                    withTimeout(15_000) { finish.await() }
                }
            }
            assertEquals(message, app.chatRepository.getMessage(message.id, session.id))
            assertEquals(expectedRows, app.voiceMessageRepository.listForMessage(session.id, message.id))
            assertEquals(expectedAudio, expectedRows.associate { it.audioPath to hash(File(it.audioPath)) })
        } finally {
            withContext(Dispatchers.Main) { player.removeListener(listener) }
        }
    }

    private fun privateField(owner: Any, name: String): Any = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(owner).let(::requireNotNull)

    private suspend fun invokeCoordinatorSuspend(name: String, vararg args: Any?): Any? =
        suspendCoroutineUninterceptedOrReturn { continuation ->
            val coordinator = app.fishAudioGenerationCoordinator
            val method = coordinator.javaClass.declaredMethods.single { it.name == name && it.parameterCount == args.size + 1 }
                .apply { isAccessible = true }
            try { method.invoke(coordinator, *args, continuation) }
            catch (error: java.lang.reflect.InvocationTargetException) { throw error.targetException }
        }

    private fun controls(name: String) = compose.onAllNodes(
        hasClickAction() and (hasContentDescription("语音 · Synthetic-$name", substring = true) or
            hasContentDescription("语音消息，${if (name == "A") 1 else 2} 秒", substring = true)))
    private fun click(name: String) = controls(name)[0].performClick()
    private fun progress(name: String) = compose.onNodeWithContentDescription("语音播放进度 · Synthetic-$name")
    private fun startA() { click("A"); await { app.voicePlaybackController.state.value.currentVoiceId == a.id &&
        app.voicePlaybackController.state.value.isPlaying && position() >= 500L } }
    private fun await(block: () -> Boolean) = compose.waitUntil(15_000, block)
    private fun position(): Long { var value = 0L; compose.runOnUiThread { value = player.currentPosition }; return value }
    private fun duration(): Long { var value = 0L; compose.runOnUiThread { value = player.duration }; return value }
    private fun playWhenReady(): Boolean { var value = false; compose.runOnUiThread { value = player.playWhenReady }; return value }
    private fun assertPreserved() = runBlocking {
        assertEquals(message, app.chatRepository.getMessage(message.id, session.id))
        assertEquals(listOf(a, b), app.voiceMessageRepository.listForMessage(session.id, message.id))
        assertEquals(44 + 8_000 * 16, File(a.audioPath).length().toInt())
        assertEquals(44 + 12_000 * 16, File(b.audioPath).length().toInt())
        assertEquals(audioHashes, listOf(a, b).map { hash(File(it.audioPath)) })
    }
    private fun hash(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
    private fun voice(name: String, actualMs: Int, storedMs: Long, order: Long): GeneratedVoiceMessage {
        val data = ByteBuffer.allocate(44 + actualMs * 16).order(ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(data.capacity() - 8).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(8_000).putInt(16_000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(data.capacity() - 44)
        while (data.hasRemaining()) data.putShort(0)
        val file = File(root, "$name.wav").apply { writeBytes(data.array()) }
        return GeneratedVoiceMessage(id = "${session.id}-$name", sessionId = session.id, messageId = message.id,
            messageVersionId = MessageAlternativeVersionPolicy.activeVersionId(message), sourceOrder = order,
            sourceSegmentKind = VoiceGenerationPolicy.WHOLE_MESSAGE_SOURCE_KIND, sourceSpeakerName = "",
            sourceText = message.content, taggedText = message.content, characterId = "synthetic-$name",
            characterName = "Synthetic-$name", voice = FishAudioVoiceBinding("synthetic", "Synthetic"),
            fishModelId = "synthetic", audioPath = file.path, durationMs = storedMs, byteLength = file.length(),
            createdAt = order + 1, updatedAt = order + 1)
    }
}
