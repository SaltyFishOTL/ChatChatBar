package com.example.chatbar.domain.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.example.chatbar.data.local.entity.GeneratedVoiceMessage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class VoicePlaybackState(
    val currentVoiceId: String? = null,
    val isPlaying: Boolean = false,
    val queueVoiceIds: List<String> = emptyList(),
    val isPaused: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val canSeek: Boolean = false
)

class VoicePlaybackController(context: Context) {
    private val playerHandler = Handler(Looper.getMainLooper())
    private val player: ExoPlayer = ExoPlayer.Builder(context).build().apply {
        setAudioAttributes(
            AudioAttributes.Builder()
                .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                .setUsage(C.USAGE_MEDIA)
                .build(),
            true
        )
    }
    private val _state = MutableStateFlow(VoicePlaybackState())
    val state: StateFlow<VoicePlaybackState> = _state.asStateFlow()
    private val progressUpdate = Runnable { publish() }

    init {
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = publish()
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) = stopOnPlayerThread()
        })
    }

    fun playSingle(voice: GeneratedVoiceMessage) {
        runOnPlayerThread {
            playSequenceOnPlayerThread(listOf(voice))
        }
    }

    fun playSequence(voices: List<GeneratedVoiceMessage>) {
        runOnPlayerThread {
            playSequenceOnPlayerThread(voices)
        }
    }

    private fun playSequenceOnPlayerThread(voices: List<GeneratedVoiceMessage>) {
        val playable = voices.filter { File(it.audioPath).isFile }
        if (playable.isEmpty()) {
            stopOnPlayerThread()
            return
        }
        player.stop()
        player.clearMediaItems()
        playable.forEach { voice ->
            player.addMediaItem(
                MediaItem.Builder()
                    .setMediaId(voice.id)
                    .setUri(File(voice.audioPath).toURI().toString())
                    .build()
            )
        }
        player.prepare()
        player.play()
        publish()
    }

    fun enqueueSequence(voices: List<GeneratedVoiceMessage>) {
        runOnPlayerThread {
            enqueueSequenceOnPlayerThread(voices)
        }
    }

    private fun enqueueSequenceOnPlayerThread(voices: List<GeneratedVoiceMessage>) {
        val playable = voices.filter { File(it.audioPath).isFile }
        if (playable.isEmpty()) return
        if (player.mediaItemCount == 0 || player.playbackState == Player.STATE_ENDED) {
            playSequenceOnPlayerThread(playable)
            return
        }
        playable.forEach { voice ->
            player.addMediaItem(
                MediaItem.Builder()
                    .setMediaId(voice.id)
                    .setUri(File(voice.audioPath).toURI().toString())
                    .build()
            )
        }
        publish()
    }

    fun playPreview(path: String) {
        runOnPlayerThread {
            playPreviewOnPlayerThread(path)
        }
    }

    private fun playPreviewOnPlayerThread(path: String) {
        val file = File(path)
        if (!file.isFile) return
        player.stop()
        player.clearMediaItems()
        player.setMediaItem(
            MediaItem.Builder()
                .setMediaId(PREVIEW_MEDIA_ID)
                .setUri(file.toURI().toString())
                .build()
        )
        player.prepare()
        player.play()
        publish()
    }

    /** Called under the coordinator's current-row admission, on the player thread. */
    internal fun toggleCurrent(voiceId: String): Boolean {
        check(Looper.myLooper() == playerHandler.looper)
        if (player.currentMediaItem?.mediaId != voiceId ||
            player.playbackState !in listOf(Player.STATE_READY, Player.STATE_BUFFERING)
        ) return false
        if (player.playWhenReady) player.pause() else player.play()
        publish()
        return true
    }

    /** Regeneration retains the row ID but replaces its immutable audio artifact. */
    fun seekTo(voice: GeneratedVoiceMessage, positionMs: Long) {
        runOnPlayerThread {
            if (player.currentMediaItem?.mediaId != voice.id ||
                player.currentMediaItem?.localConfiguration?.uri?.toString() != File(voice.audioPath).toURI().toString() ||
                player.playbackState !in listOf(Player.STATE_READY, Player.STATE_BUFFERING) ||
                !player.isCurrentMediaItemSeekable || player.duration <= 0L
            ) return@runOnPlayerThread
            player.seekTo(positionMs.coerceIn(0L, player.duration))
            publish()
        }
    }

    /** Remove deleted recordings before their files can be unlinked. */
    internal suspend fun removeQueuedVoices(ids: Set<String>) {
        if (ids.isEmpty()) return
        withContext(Dispatchers.Main.immediate) {
            val indices = (0 until player.mediaItemCount).filter { player.getMediaItemAt(it).mediaId in ids }
            if (indices.isEmpty()) return@withContext
            if (indices.size == player.mediaItemCount) {
                stopOnPlayerThread()
            } else {
                val current = player.currentMediaItemIndex
                // Drop removed upcoming items before removing the current item can advance to one.
                indices.asReversed().filterNot { it == current }.forEach(player::removeMediaItem)
                if (current in indices) {
                    player.removeMediaItem(current - indices.count { it < current })
                }
                publish()
            }
        }
    }

    fun stop() {
        runOnPlayerThread(::stopOnPlayerThread)
    }

    private fun stopOnPlayerThread() {
        playerHandler.removeCallbacks(progressUpdate)
        player.stop()
        player.clearMediaItems()
        _state.value = VoicePlaybackState()
    }

    private fun runOnPlayerThread(action: () -> Unit) {
        if (Looper.myLooper() == playerHandler.looper) {
            action()
        } else {
            playerHandler.post(action)
        }
    }

    private fun publish() {
        playerHandler.removeCallbacks(progressUpdate)
        if (player.mediaItemCount == 0 || player.playbackState == Player.STATE_ENDED) {
            _state.value = VoicePlaybackState()
            return
        }
        val ids = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        _state.value = VoicePlaybackState(
            currentVoiceId = player.currentMediaItem?.mediaId,
            isPlaying = player.isPlaying,
            queueVoiceIds = ids,
            isPaused = !player.playWhenReady && player.playbackState in listOf(Player.STATE_READY, Player.STATE_BUFFERING),
            positionMs = player.currentPosition.coerceAtLeast(0L).let { if (duration > 0L) it.coerceAtMost(duration) else it },
            durationMs = duration,
            canSeek = duration > 0L && player.isCurrentMediaItemSeekable
        )
        if (player.isPlaying) playerHandler.postDelayed(progressUpdate, 200L)
    }

    private companion object {
        const val PREVIEW_MEDIA_ID = "__fish_preview__"
    }
}
