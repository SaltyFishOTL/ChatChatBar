package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.PlayerAvatar
import com.example.chatbar.data.local.entity.PlayerAvatarSource
import com.example.chatbar.domain.backup.BackupDataRegistry
import com.example.chatbar.domain.backup.LocalDataMaintenance
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable

/** Only explicitly registered app-private avatar paths are eligible; never sweep an image directory. */
internal class PlayerAvatarMediaRetention(private val storage: JsonFileStorage, private val images: File) {
    private val mutations = Mutex()
    private val scheduling = Any()
    private var deferred = false
    private var collectionRequested = false
    private var collectionRunning = false
    init { synchronized(pins) { collectors[images.canonicalPath] = ::requestCollection } }

    /** Coalesce scans while retaining a trailing request for saves made during an active scan. */
    private fun requestCollection() {
        synchronized(scheduling) {
            collectionRequested = true
            if (collectionRunning) return
            collectionRunning = true
        }
        scope.launch {
            try {
                while (synchronized(scheduling) {
                    if (collectionRequested) { collectionRequested = false; true }
                    else { collectionRunning = false; false }
                }) collectSafely()
            } catch (error: Throwable) {
                val retry = synchronized(scheduling) { collectionRunning = false; collectionRequested }
                if (retry) requestCollection()
                throw error
            }
        }
    }

    suspend fun <T> changing(oldAvatar: PlayerAvatar?, newAvatar: PlayerAvatar?, write: suspend () -> T): T {
        val oldPath = oldAvatar?.imagePath
        val newPath = newAvatar?.imagePath
        val reactivatingImage = newAvatar?.source == PlayerAvatarSource.IMAGE && oldAvatar?.source != PlayerAvatarSource.IMAGE
        // Preserve unrelated writes of legacy broken references, but validate explicit reactivation.
        if (oldPath == newPath && !reactivatingImage) return write()
        val paths = listOfNotNull(oldPath, newPath).mapNotNull(::managedPath).toSet()
        if (paths.isEmpty()) return write()
        val held = paths.map { hold(images, it, notify = false) }
        try {
            newPath?.let(::managedPath)?.let { require(File(it).isFile) { "玩家头像文件已不可用，请重新选择。" } }
            // Register before mutation: cancellation or process death cannot lose the retirement intent.
            registerCandidates(paths)
            return write()
        } finally {
            held.forEach(AutoCloseable::close)
            requestCollection()
        }
    }

    /** Also accepts pinned images retired by an existing card/reply cleanup, without a directory sweep. */
    suspend fun registerCandidates(paths: Collection<String>) {
        for (path in paths.mapNotNull(::managedPath).toSet()) {
            val id = MessageDigest.getInstance("SHA-256").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }
            storage.saveEntity(TYPE, id, Candidate(id,path), Candidate.serializer())
        }
    }

    suspend fun collectSafely() {
        // Entity rollback cannot reconstruct an image deleted before a restore commits.
        // Production restore holds this process-wide barrier across journal commit/recovery.
        if (SaveSlotRestoreJournal.recording || LocalDataMaintenance.backgroundBlocked.value) {
            if (LocalDataMaintenance.backgroundBlocked.value) collectAfterMaintenance()
            return
        }
        try {
            coroutineScope {
                val collector = currentCoroutineContext().job
                val yielding = launch(start = CoroutineStart.UNDISPATCHED) {
                    LocalDataMaintenance.backgroundBlocked.first { it }
                    collector.cancel(LocalDataMaintenance.BackgroundMaintenanceRequested())
                }
                try { collect() } finally { yielding.cancel() }
            }
        }
        catch (e: LocalDataMaintenance.BackgroundMaintenanceRequested) {
            currentCoroutineContext().ensureActive()
            collectAfterMaintenance()
        }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (LocalDataMaintenance.backgroundBlocked.value) collectAfterMaintenance()
            // Keep both file and durable candidate when references cannot be read or deletion is refused.
            System.err.println("Player avatar cleanup deferred: ${e.javaClass.simpleName}")
        }
    }

    private fun collectAfterMaintenance() = synchronized(scheduling) {
        if (deferred) return@synchronized
        deferred = true
        scope.launch {
            LocalDataMaintenance.backgroundBlocked.first { !it }
            delay(50)
            synchronized(scheduling) { deferred = false }
            requestCollection()
        }
        Unit
    }

    private suspend fun collect() = mutations.withLock {
        val rows = storage.loadAll(TYPE,Candidate.serializer(),requireComplete=true)
        val candidates = rows.mapNotNull { managedPath(it.path) }.toSet()
        storage.deleteUnreferencedRegisteredMediaInBackground(candidates,BackupDataRegistry.entitySerializers.keys) { path ->
            if (managedPath(path)==path) Files.deleteIfExists(File(path).toPath())
        }
        for (row in rows) {
            if (managedPath(row.path)==null || !File(row.path).exists()) storage.deleteEntity<Candidate>(TYPE,row.id,requireSuccess=true)
        }
    }

    private fun managedPath(path: String): String? {
        val canonical = runCatching { storage.canonicalMediaPath(path) }.getOrNull() ?: return null
        val root = images.canonicalFile
        val expectedRoot = File(requireNotNull(images.absoluteFile.parentFile).canonicalFile,images.name)
        val target = File(canonical)
        return canonical.takeIf { root==expectedRoot && target.toPath().startsWith(root.toPath()) && target!=root && !target.isDirectory }
    }

    @Serializable private data class Candidate(val id:String,val path:String)

    companion object {
        private const val TYPE="pending_player_avatar_retirements"
        private val pins=mutableMapOf<String,Int>()
        private val collectors=mutableMapOf<String,()->Unit>()
        private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)

        /** Common registered-media deletion gate, shared by avatar, character and reply cleanup. */
        fun deleteOrHold(images: File, path: String, delete: () -> Unit): AutoCloseable? = synchronized(pins) {
            if ((pins[path] ?: 0)>0) hold(images,path)
            else { delete(); null }
        }

        /** Active drafts and in-flight saves are references too, until they release this idempotent pin. */
        fun hold(images:File,path:String?,notify:Boolean=true):AutoCloseable {
            val canonical=path?.let { runCatching { BackupDataRegistry.canonicalLocalMediaPath(requireNotNull(images.absoluteFile.parentFile),it) }.getOrNull() }
            if (canonical==null) return AutoCloseable {}
            val root=images.canonicalPath
            synchronized(pins) { pins[canonical]=(pins[canonical] ?: 0)+1 }
            var released=false
            return AutoCloseable {
                val collect=synchronized(pins) {
                    if (released) return@AutoCloseable
                    released=true
                    val left=requireNotNull(pins[canonical])-1
                    if (left==0) pins.remove(canonical) else pins[canonical]=left
                    if (notify && left==0) collectors[root] else null
                }
                collect?.invoke()
            }
        }
    }
}
