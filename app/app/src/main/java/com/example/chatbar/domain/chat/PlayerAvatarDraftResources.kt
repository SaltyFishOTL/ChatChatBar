package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.PlayerAvatar
import com.example.chatbar.domain.backup.LocalDataMaintenance
import java.io.File
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Owns uncommitted imports; committed files are retired only by the persisted-reference collector. */
class PlayerAvatarDraftResources(
    private val images: File,
    private val newName: () -> String = { "player_avatar_${UUID.randomUUID()}.img" },
) {
    private class Entry(val file: File, val generation: Long, var created: Boolean = false, var importing: Boolean = true, var pins: Int = 0)
    private val monitor = Any()
    private val entries = linkedSetOf<Entry>()
    private val discarded = linkedSetOf<Entry>()
    private var closed = false
    private var generation = 0L
    private var cleanupScheduled = false
    private var selectionPath: String? = null
    private var selectionPin: AutoCloseable? = null

    /** A live editor may still select an image that another settings owner just replaced. */
    fun retainSelection(avatar: PlayerAvatar?) {
        val previous = synchronized(monitor) {
            if (closed || selectionPath == avatar?.imagePath) return
            val old = selectionPin
            selectionPin = PlayerAvatarMediaRetention.hold(images, avatar?.imagePath)
            selectionPath = avatar?.imagePath
            old
        }
        previous?.close()
    }

    /** The accept callback runs in the caller's context, after IO, and must not suspend. */
    suspend fun importImage(open: () -> InputStream, validate: (File) -> Unit, accept: (File) -> Boolean): Boolean {
        val entry = synchronized(monitor) {
            check(!closed) { "设置草稿已关闭" }
            val name = newName()
            require(name.isNotBlank() && File(name).name == name && name != "." && name != "..")
            Entry(File(images, name), generation).also { entries.add(it) }
        }
        var accepted = false
        try {
            withContext(Dispatchers.IO) {
                val coroutine = currentCoroutineContext()
                LocalDataMaintenance.access {
                    coroutine.ensureActive()
                    check(images.isDirectory || images.mkdirs()) { "无法创建头像目录" }
                    // Ownership starts only after exclusive creation; a collision cannot truncate an old image.
                    check(entry.file.createNewFile()) { "头像文件已存在，请重新选择" }
                    synchronized(monitor) { entry.created = true }
                    open().use { input -> entry.file.outputStream().use { output ->
                        val bytes = ByteArray(8192)
                        var total = 0L
                        while (true) {
                            coroutine.ensureActive()
                            val count = input.read(bytes)
                            if (count < 0) break
                            total += count
                            require(total <= 32L * 1024 * 1024) { "头像图片不能超过 32 MiB" }
                            output.write(bytes, 0, count)
                        }
                    } }
                    coroutine.ensureActive()
                    validate(entry.file)
                }
            }
            accepted = synchronized(monitor) { !closed && entry.generation == generation } && accept(entry.file)
            return accepted
        } finally {
            synchronized(monitor) {
                entry.importing = false
                if (!accepted) discarded.add(entry)
            }
            cleanup()
        }
    }

    /** Pin before scheduling a save, so leaving a page cannot unlink an in-progress write's image. */
    fun beginSave(avatar: PlayerAvatar?): SaveLease? = synchronized(monitor) {
        check(!closed) { "设置草稿已关闭" }
        val snapshot = entries.filter { !it.importing }.map { it.file.absolutePath }.toSet()
        if (snapshot.isEmpty() && avatar?.imagePath == null) return@synchronized null
        val selected = entries.singleOrNull { it.created && !it.importing && it.file.absolutePath == avatar?.imagePath }
        selected?.let { it.pins++ }
        SaveLease(selected?.file?.absolutePath, snapshot, PlayerAvatarMediaRetention.hold(images, avatar?.imagePath))
    }

    inner class SaveLease internal constructor(private val selectedPath: String?, private val snapshot: Set<String>, private val held: AutoCloseable) {
        private var finished = false

        fun committed(actualAvatar: PlayerAvatar?) = finish(actualAvatar, true)
        fun failed() = finish(null, false)

        private fun finish(actualAvatar: PlayerAvatar?, succeeded: Boolean) {
            synchronized(monitor) {
                if (finished) return
                finished = true
                val selected = entries.singleOrNull { it.file.absolutePath == selectedPath }
                selected?.let { it.pins-- }
                if (succeeded) {
                    if (selected != null && selected.file.absolutePath == actualAvatar?.imagePath) {
                        entries.remove(selected)
                        discarded.remove(selected)
                    }
                    discarded.addAll(entries.filter { it.file.absolutePath in snapshot })
                }
            }
            held.close()
            cleanup()
        }
    }

    fun discard() {
        synchronized(monitor) { generation++; discarded.addAll(entries) }
        cleanup()
    }

    /** Discard/owner disposal is idempotent; active imports and saves release their pins at completion. */
    fun close() {
        val held = synchronized(monitor) { closed = true; selectionPin.also { selectionPin = null } }
        held?.close()
        cleanup()
    }

    private fun cleanup() {
        synchronized(monitor) {
            if (closed) discarded.addAll(entries)
            val eligible = discarded.filter { !it.importing && it.pins == 0 }
            if (eligible.isEmpty()) return
            val access = LocalDataMaintenance.tryEnter()
            if (access != null) {
                access.use {
                    eligible.forEach { entry ->
                        val removed = runCatching { !entry.created || !entry.file.exists() || entry.file.delete() }.getOrDefault(false)
                        if (removed) {
                            discarded.remove(entry)
                            entries.remove(entry)
                        }
                    }
                }
            }
            // A filesystem refusal retains the file for the next lifecycle cleanup; do not spin forever.
            if (access == null && discarded.any { !it.importing && it.pins == 0 } && !cleanupScheduled) {
                cleanupScheduled = true
                cleanupScope.launch {
                    // A migration can temporarily deny access. Do not bypass its barrier or delete old resources.
                    LocalDataMaintenance.blocked.first { !it }
                    delay(50)
                    synchronized(monitor) { cleanupScheduled = false }
                    cleanup()
                }
            }
        }
    }

    companion object {
        private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
