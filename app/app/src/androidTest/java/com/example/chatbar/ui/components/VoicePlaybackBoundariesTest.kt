package com.example.chatbar.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.data.repository.VoiceMessagePlacement
import com.example.chatbar.domain.voice.VoicePlaybackState
import com.example.chatbar.ui.kit.ChatBarTheme
import java.io.File
import java.util.UUID
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class VoicePlaybackBoundariesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val files = mutableListOf<File>()
    @After fun cleanup() { files.forEach(File::delete) }
    private fun fixture(available: Boolean = true): Pair<ChatMessage, GeneratedVoiceMessage> {
        val file = File(compose.activity.cacheDir, "voice-controls-${UUID.randomUUID()}.wav").also {
            files += it; if (available) it.writeBytes(byteArrayOf(0))
        }
        val message = ChatMessage.create("synthetic", MessageRole.ASSISTANT, "")
        return message to GeneratedVoiceMessage(id = "synthetic-voice", sessionId = message.sessionId,
            messageId = message.id, sourceOrder = 0, sourceSegmentKind = "dialogue", sourceSpeakerName = "Synthetic",
            sourceText = "Synthetic", taggedText = "Synthetic", characterId = "synthetic", characterName = "Synthetic",
            voice = FishAudioVoiceBinding("synthetic", "Synthetic"), fishModelId = "synthetic", audioPath = file.path,
            durationMs = 1_000, byteLength = file.length(), createdAt = 1, updatedAt = 1)
    }

    @Test fun slantedVerticalMotionScrollsParentWithoutSeeking() {
        lateinit var scroll: ScrollState
        val seeks = mutableListOf<Long>()
        compose.setContent { ChatBarTheme {
            scroll = rememberScrollState()
            Column(Modifier.height(200.dp).verticalScroll(scroll)) {
                Spacer(Modifier.height(40.dp))
                VoicePlaybackProgress(4_000, 8_000, true, "Synthetic progress", { seeks += it },
                    Modifier.fillMaxWidth().testTag("progress"))
                Spacer(Modifier.height(600.dp))
            }
        } }
        compose.onNodeWithTag("progress").performTouchInput {
            down(Offset(width * .75f, centerY))
            moveTo(Offset(width * .755f, centerY - 30f), 32)
            moveTo(Offset(width * .76f, centerY - 90f), 32)
            up()
        }
        compose.runOnIdle {
            assertTrue("Vertical swipe must reach scroll parent", scroll.value > 0)
            assertTrue("Vertical swipe must never seek", seeks.isEmpty())
        }
    }

    @Test fun tapAndHorizontalDragStillSeekWithoutScrollingParent() {
        lateinit var scroll: ScrollState
        val seeks = mutableListOf<Long>()
        compose.setContent { ChatBarTheme {
            scroll = rememberScrollState()
            Column(Modifier.height(200.dp).verticalScroll(scroll)) {
                VoicePlaybackProgress(4_000, 10_000, true, "Synthetic progress", { seeks += it },
                    Modifier.fillMaxWidth().testTag("progress"))
                Spacer(Modifier.height(600.dp))
            }
        } }
        val progress = compose.onNodeWithTag("progress")
        progress.performTouchInput { click(Offset(width * .7f, centerY)) }
        compose.runOnIdle { assertEquals(1, seeks.size); assertTrue(seeks.single() in 6_900L..7_100L) }
        progress.performTouchInput { swipe(Offset(width * .2f, centerY), Offset(width * .8f, centerY), 300) }
        compose.runOnIdle {
            assertEquals(2, seeks.size); assertTrue(seeks.last() in 7_900L..8_100L)
            assertEquals(0, scroll.value)
        }
    }

    @Test fun screenshotSelectionSelectsVoiceInsteadOfStartingPlayback() {
        val (message, voice) = fixture()
        var played = false; var selected: String? = null
        compose.setContent { ChatBarTheme {
            ChatBubble(message = message, voicePlacements = listOf(VoiceMessagePlacement(voice, null)),
                selectionMode = true, onVoiceClick = { played = true }, onToggleBlockSelected = { selected = it })
        } }
        compose.onNode(hasContentDescription("语音", substring = true) and hasClickAction()).performClick()
        assertNotNull(selected); assertFalse(played)
        compose.onNodeWithContentDescription("语音播放进度 · Synthetic").assertDoesNotExist()
    }

    @Test fun exportHasNoInteractiveProgressAndCannotStartPlayback() {
        val (message, voice) = fixture(); var played = false
        compose.setContent { ChatBarTheme {
            ChatBubble(message = message, voicePlacements = listOf(VoiceMessagePlacement(voice, null)),
                exportMode = true, onVoiceClick = { played = true })
        } }
        compose.onNode(hasContentDescription("语音", substring = true) and hasClickAction()).performTouchInput { click() }
        assertFalse(played)
        compose.onNodeWithContentDescription("语音播放进度 · Synthetic").assertDoesNotExist()
    }

    @Test fun unavailableFileKeepsLongPressButCannotPlayOrSeek() {
        val (message, voice) = fixture(false); var played = false; var menu = false
        compose.setContent { ChatBarTheme {
            ChatBubble(message = message, voicePlacements = listOf(VoiceMessagePlacement(voice, null)),
                onVoiceClick = { played = true }, onVoiceLongPress = { menu = true })
        } }
        val row = compose.onNode(hasContentDescription("本地文件不可用", substring = true) and hasClickAction())
        row.performTouchInput { click() }; assertFalse(played)
        row.performTouchInput { longClick() }; assertTrue(menu)
        compose.onNodeWithContentDescription("语音播放进度 · Synthetic")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetProgress))
    }

    @Test fun narrowVoiceRowKeepsStopTouchTarget() {
        val (message, voice) = fixture(); var stopped = false
        compose.setContent { ChatBarTheme { Box(Modifier.width(224.dp)) {
            ChatBubble(message = message, voicePlacements = listOf(VoiceMessagePlacement(voice, null)),
                voicePlaybackState = VoicePlaybackState(voice.id, true, listOf(voice.id)), onVoiceStop = { stopped = true })
        } } }
        compose.onNodeWithContentDescription("停止语音播放").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        assertTrue(stopped)
    }
}
