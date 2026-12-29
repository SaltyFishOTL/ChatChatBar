package com.example.chatbar.data.local

import android.content.Context
import com.example.chatbar.domain.chat.SaveSlotRestoreJournal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.io.OutputStream
import java.io.Reader
import java.io.Writer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID
import com.example.chatbar.domain.image.NovelAiInlinePayloadStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

/**
 * 通用JSON文件存储 - 将可序列化实体保存为JSON文件
 *
 * 目录结构: filesDir/entities/<entityType>/<id>.json
 * 单例文件: filesDir/entities/<entityType>.json
 */
class JsonFileStorage(private val context: Context) {
    internal val playerAvatarMedia by lazy {
        com.example.chatbar.domain.chat.PlayerAvatarMediaRetention(this, File(context.filesDir, "images"))
    }
    internal fun canonicalMediaPath(path: String): String? =
        com.example.chatbar.domain.backup.BackupDataRegistry.canonicalLocalMediaPath(context.filesDir, path)

    internal fun canonicalCharacterMediaPath(path: String): String? {
        val canonical = canonicalMediaPath(path) ?: return null
        val target = File(canonical).toPath()
        val root = context.filesDir.canonicalFile.toPath()
        return canonical.takeIf { listOf("images", "documents").any { directory ->
            val owner = root.resolve(directory)
            target != owner && target.startsWith(owner)
        } }
    }

    internal suspend fun deleteUnreferencedRegisteredMedia(
        candidates: Set<String>,
        types: Set<String>,
        guard: suspend (suspend () -> Boolean) -> Boolean = { it() },
        delete: (String) -> Unit
    ) = deleteRegisteredMediaChecked(candidates, types, guard, delete) { }

    internal suspend fun deleteUnreferencedRegisteredMediaInBackground(
        candidates: Set<String>, types: Set<String>, delete: (String) -> Unit
    ) {
        val caller = currentCoroutineContext()
        deleteRegisteredMediaChecked(candidates, types, { it() }, delete) {
            com.example.chatbar.domain.backup.LocalDataMaintenance.checkBackgroundAccess()
            caller.ensureActive()
        }
    }

    private suspend fun deleteRegisteredMediaChecked(
        candidates: Set<String>, types: Set<String>,
        guard: suspend (suspend () -> Boolean) -> Boolean,
        delete: (String) -> Unit, checkActive: () -> Unit
    ) = com.example.chatbar.domain.backup.LocalDataMaintenance.access {
        checkActive()
        if (candidates.isEmpty()) return@access
        val locks = types.sorted().map(::mutexFor)
        suspend fun <T> withLocks(index: Int, action: suspend () -> T): T =
            if (index == locks.size) action()
            else locks[index].withStorageAccess { withLocks(index + 1, action) }

        repeat(3) {
            checkActive()
            val revisions = withLocks(0) { types.associateWith(::entityWriteRevision) }
            val unreferenced = candidates.toMutableSet()
            var scanError: Exception? = null
            try {
                withContext(Dispatchers.IO) {
                    com.example.chatbar.domain.backup.BackupDataRegistry.retainReferencedMedia(
                        context.filesDir, unreferenced, types, checkActive
                    )
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                scanError = error
            }
            val settled = guard {
                withLocks(0) {
                    checkActive()
                    if (revisions.any { (type, revision) -> entityWriteRevision(type) != revision }) {
                        false
                    } else {
                        scanError?.let { throw it }
                        withContext(Dispatchers.IO) {
                            unreferenced.forEach { path ->
                                checkActive()
                                val held = com.example.chatbar.domain.chat.PlayerAvatarMediaRetention.deleteOrHold(
                                    File(context.filesDir, "images"), path
                                ) { delete(path) }
                                if (held != null) {
                                    // Transfer a skipped image to durable cleanup before its last live pin can end.
                                    try {
                                        withContext(kotlinx.coroutines.NonCancellable) { playerAvatarMedia.registerCandidates(listOf(path)) }
                                    } finally { held.close() }
                                }
                            }
                        }
                        true
                    }
                }
            }
            if (settled) return@access
        }
        throw IOException("附件引用正在变化，清理将在重试时继续")
    }


    data class FileSetSignature(
        val count: Int,
        val fingerprint: Long
    )

    companion object {
        private const val ENTITIES_DIR = "entities"
    }

    val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val entityMutexes = ConcurrentHashMap<String, Mutex>()
    private val entityWriteRevisions = ConcurrentHashMap<String, Long>()
    private val _singletonReadFailures = MutableStateFlow<Map<String, SingletonReadException>>(emptyMap())
    val singletonReadFailures = _singletonReadFailures.asStateFlow()
    private val failedSingletonReaders = ConcurrentHashMap<String, suspend () -> Unit>()
    private val validatedSingletons = ConcurrentHashMap<String, Pair<KSerializer<*>, FileStamp>>()
    private val entityWriteSignals = ConcurrentHashMap<String, MutableStateFlow<EntityWriteSignal>>()
    private val inlinePayloads by lazy { NovelAiInlinePayloadStore(context.filesDir) }

    internal data class EntityWriteSignal(
        val revision: Long = 0,
        val recovery: Long = 0,
        val changedIds: Set<String>? = null
    )
    internal data class FileStamp(val size: Long, val modified: FileTime, val key: Any?)
    internal data class DirectoryFingerprint(val lastModified: String, val fileCount: Int, val namesHash: Long)
    internal data class EntityDirectorySnapshot(val fingerprint: DirectoryFingerprint, val ids: List<String>)

    internal fun observeEntityWriteRevision(entityType: String) = writeSignal(entityType).asStateFlow()

    private fun writeSignal(entityType: String) =
        entityWriteSignals.computeIfAbsent(entityType) { MutableStateFlow(EntityWriteSignal()) }

    sealed interface SingletonReadResult<out T> {
        data object Missing : SingletonReadResult<Nothing>
        data class Valid<T>(val value: T) : SingletonReadResult<T>
        data class Corrupt(val cause: Exception) : SingletonReadResult<Nothing>
        data class ReadError(val cause: IOException) : SingletonReadResult<Nothing>
    }

    class SingletonReadException(
        val entityType: String,
        val corrupt: Boolean,
        cause: Exception
    ) : IOException(
        if (corrupt) "本地数据无法解析：$entityType。原文件已保留，未重置为默认值。"
        else "本地数据读取失败：$entityType。原文件已保留，请检查存储后重试。",
        cause
    )

    // 每种实体类型的内存缓存 + Flow通知
    private val cacheFlows = ConcurrentHashMap<String, MutableStateFlow<Map<String, Any>>>()

    private fun mutexFor(entityType: String): Mutex =
        entityMutexes.computeIfAbsent(entityType) { Mutex() }

    private suspend inline fun <T> Mutex.withStorageAccess(block: () -> T): T =
        com.example.chatbar.domain.backup.LocalDataMaintenance.access { withLock { block() } }

    internal fun entityWriteRevision(entityType: String): Long = entityWriteRevisions[entityType] ?: 0L

    internal fun invalidateRecoveredEntities(entityTypes: Set<String>) {
        entityTypes.forEach { type ->
            cacheFlows[type]?.value = emptyMap()
            validatedSingletons.remove(type)
            entityWriteRevisions[type] = entityWriteRevision(type) + 1
            writeSignal(type).update { EntityWriteSignal(it.revision + 1, it.recovery + 1) }
        }
    }

    private suspend inline fun <T> mutateEntities(
        entityType: String,
        changedIds: () -> Set<String>? = { null },
        block: () -> T
    ): T =
        mutexFor(entityType).withStorageAccess {
            entityWriteRevisions[entityType] = entityWriteRevision(entityType) + 1
            try {
                block()
            } finally {
                // Publish after the write so observers cannot snapshot an unfinished replacement.
                entityWriteSignals[entityType]?.let { signal ->
                    val ids = changedIds()
                    signal.update { it.copy(revision = it.revision + 1, changedIds = ids) }
                }
            }
        }

    internal suspend fun entityDirectorySnapshot(entityType: String): EntityDirectorySnapshot =
        mutexFor(entityType).withStorageAccess {
            withContext(Dispatchers.IO) {
                val dir = entityDir(entityType)
                val names = dir.list { _, name -> name.endsWith(".json") }
                    ?: throw IOException("无法读取 $entityType 文件目录")
                val attrs = Files.readAttributes(dir.toPath(), BasicFileAttributes::class.java)
                names.sort()
                val namesHash = names.fold(1L) { hash, name -> hash * 31 + name.hashCode() }
                EntityDirectorySnapshot(
                    DirectoryFingerprint("${attrs.lastModifiedTime()}:${attrs.fileKey()}", names.size, namesHash),
                    names.map { it.removeSuffix(".json") }
                )
            }
        }

    internal suspend fun entityFileStamps(entityType: String, ids: List<String>): Map<String, FileStamp> =
        withContext(Dispatchers.IO) {
            val dir = entityDir(entityType)
            // The caller brackets this scan with directory snapshots and write revisions.
            // Per-record decoding still takes the normal storage lock.
            buildMap {
                ids.forEach { id ->
                    ensureActive()
                    fileStamp(File(dir, "$id.json"))?.let { put(id, it) }
                }
            }
        }

    internal suspend fun entityFileStamp(entityType: String, id: String): FileStamp? =
        mutexFor(entityType).withStorageAccess {
            withContext(Dispatchers.IO) { fileStamp(entityFile(entityType, id)) }
        }

    internal suspend fun <T : Any> loadEntityWithStamp(
        entityType: String, id: String, serializer: KSerializer<T>
    ): Pair<T, FileStamp>? = mutexFor(entityType).withStorageAccess {
        withContext(Dispatchers.IO) {
            val file = entityFile(entityType, id)
            try {
                val value = decodeStoredJson(file, serializer)
                fileStamp(file)?.let { value to it }
            } catch (_: NoSuchFileException) {
                null
            }
        }
    }

    private fun fileStamp(file: File): FileStamp? = try {
        val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
        if (attrs.isRegularFile) FileStamp(attrs.size(), attrs.lastModifiedTime(), attrs.fileKey()) else null
    } catch (_: NoSuchFileException) {
        null
    }

    internal suspend fun listEntityIdsUncached(entityType: String): List<String> =
        mutexFor(entityType).withStorageAccess {
            withContext(Dispatchers.IO) {
                val files = entityDir(entityType).listFiles { file -> file.extension == "json" }
                    ?: throw IOException("无法读取 $entityType 文件目录")
                files.map { it.nameWithoutExtension }
            }
        }

    /** Each record gets a short read lock, so a full-file scan does not exclude writers. */
    internal suspend fun <T : Any> scanEntityRecords(
        entityType: String,
        serializer: KSerializer<T>,
        skipMalformedRecords: Boolean = false,
        action: suspend (T) -> Unit
    ) {
        for (id in listEntityIdsUncached(entityType)) {
            currentCoroutineContext().ensureActive()
            val record = try {
                loadEntity(entityType, id, serializer, requireReadable = true)
            } catch (error: IOException) {
                if (skipMalformedRecords && error.cause is SerializationException) continue
                throw error
            }
            if (record != null) action(record)
        }
    }

    private fun entityDir(entityType: String): File {
        return File(context.filesDir, "$ENTITIES_DIR/$entityType").also {
            if (!it.exists()) it.mkdirs()
        }
    }

    private fun entityFile(entityType: String, id: String): File {
        return File(entityDir(entityType), "$id.json")
    }

    private fun singletonFile(entityType: String): File {
        return File(context.filesDir, "$ENTITIES_DIR/$entityType.json").also {
            it.parentFile?.let { parent ->
                if (!parent.exists()) parent.mkdirs()
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun <T : Any> writeJsonFile(
        file: File, entity: T, serializer: KSerializer<T>,
        checkActive: () -> Unit = {}, onPublished: ((T) -> Unit)? = null
    ) = writeJsonFileAtomically(
        file, write = { json.encodeToStream(serializer, entity, it) },
        checkActive = checkActive, publish = { onPublished?.invoke(entity) }
    )

    private fun writeJsonFileAtomically(
        file: File, write: (OutputStream) -> Unit, validate: (File) -> Unit = {},
        checkActive: () -> Unit = {}, publish: () -> Unit = {}
    ) {
        // Android's backup rules exclude the settings file and its interrupted writes.
        val stagingDir = if (file.name == "app_settings.json" && file.parentFile?.name == ENTITIES_DIR) {
            File(file.parentFile, ".app-settings-staging").also { it.mkdirs() }
        } else file.parentFile
        val tempFile = File(stagingDir, ".${file.name}.${UUID.randomUUID()}.tmp")
        try {
            tempFile.outputStream().buffered().use { output ->
                write(output)
            }
            validate(tempFile)
            checkActive()
            SaveSlotRestoreJournal.captureEntityChange(file)
            checkActive()
            try {
                Files.move(
                    tempFile.toPath(),
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tempFile.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            // Commit the repository view before storage observers can cancel this job.
            publish()
        } finally {
            tempFile.delete()
        }
    }

    private fun deleteFile(file: File, requireSuccess: Boolean = false, checkActive: () -> Unit = {}): Boolean {
        checkActive()
        SaveSlotRestoreJournal.captureEntityChange(file)
        checkActive()
        return if (requireSuccess || SaveSlotRestoreJournal.recording) Files.deleteIfExists(file.toPath()) else file.delete()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> getCacheFlow(entityType: String): MutableStateFlow<Map<String, T>> {
        return cacheFlows.computeIfAbsent(entityType) {
            MutableStateFlow(emptyMap())
        } as MutableStateFlow<Map<String, T>>
    }

    /**
     * 保存实体到JSON文件
     */
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun <T : Any> saveEntity(
        entityType: String, id: String, entity: T, serializer: KSerializer<T>
    ) = saveEntityWithPublication(entityType, id, entity, serializer)

    private fun <T : Any> freezeForPublication(entity: T, serializer: KSerializer<T>): T = try {
        json.decodeFromJsonElement(serializer, json.encodeToJsonElement(serializer, entity)).also {
            if (it != entity) throw IOException("无法冻结待发布内容，未修改文件")
        }
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        throw IOException("无法冻结待发布内容，未修改文件", error)
    }

    internal suspend fun <T : Any> saveEntityWithPublication(
        entityType: String, id: String, entity: T, serializer: KSerializer<T>,
        onPublished: ((T) -> Unit)? = null
    ) = mutateEntities(entityType) {
        // Queue before dispatch and snapshotting so a later delete or update
        // cannot commit first and then be overwritten by this older save.
        withContext(Dispatchers.IO) {
            val caller = currentCoroutineContext()
            caller.ensureActive()
            val planned = if (onPublished == null) entity else freezeForPublication(entity, serializer)
            caller.ensureActive()
            val file = entityFile(entityType, id)
            writeJsonFile(file, planned, serializer,
                checkActive = { caller.ensureActive() }, onPublished = onPublished)
            val flow = getCacheFlow<T>(entityType)
            flow.value = flow.value + (id to planned)
        }
    }

    /** Narrow migration rewrite: publish only if the latest typed row still matches.
     * The transformer owns the raw representation; validate before journal/move/cache publication. */
    internal suspend fun <T : Any> rewriteEntityIfUnchanged(
        entityType: String, id: String, expected: T, planned: T, serializer: KSerializer<T>,
        checkAdmission: () -> Unit, onPublished: ((T) -> Unit)? = null,
        onStale: ((T?) -> Unit)? = null,
        rewrite: (Reader, Writer) -> Unit
    ): Boolean = mutateEntities(entityType, changedIds = { setOf(id) }) {
        withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
            checkAdmission()
            val directory = entityDir(entityType).canonicalFile
            val file = entityFile(entityType, id)
            require(id.isNotBlank() && file.name == "$id.json" && file.canonicalFile.parentFile == directory) {
                "非法实体存储 ID：$id"
            }
            if (Files.notExists(file.toPath())) {
                val flow = getCacheFlow<T>(entityType)
                onStale?.invoke(null)
                flow.value = flow.value - id
                return@withContext false
            }
            val current = decodeStoredJson(file, serializer)
            if (current != expected) {
                val flow = getCacheFlow<T>(entityType)
                onStale?.invoke(current)
                flow.value = flow.value + (id to current)
                return@withContext false
            }
            checkAdmission()
            // Once admitted, a raw migration finishes in the protected section even if
            // its caller is cancelled. Publish the validated DTO only after the move.
            var validated: T? = null
            writeJsonFileAtomically(file, write = { output ->
                openSerializedInput(file).use { input ->
                    val decoder = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    java.io.InputStreamReader(input, decoder).buffered().use { reader ->
                        java.io.OutputStreamWriter(output, Charsets.UTF_8).buffered().also { writer ->
                            rewrite(reader, writer)
                            writer.flush()
                        }
                    }
                }
            }, validate = { staged ->
                val decoded = decodeStoredJson(staged, serializer)
                check(decoded == planned) {
                    "迁移改动超出预期，原文件已保留"
                }
                validated = decoded
            }, publish = { onPublished?.invoke(checkNotNull(validated)) })
            val flow = getCacheFlow<T>(entityType)
            flow.value = flow.value + (id to planned)
            true
        }
    }

    /**
     * 加载单个实体
     */
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun <T : Any> loadEntity(
        entityType: String,
        id: String,
        serializer: KSerializer<T>,
        requireReadable: Boolean = false
    ): T? = mutexFor(entityType).withStorageAccess {
        withContext(Dispatchers.IO) {
            val file = entityFile(entityType, id)
            if (!requireReadable && !file.exists()) return@withContext null
            try {
                decodeStoredJson(file, serializer)
            } catch (_: NoSuchFileException) {
                null
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (requireReadable) throw IOException("无法读取本地记录", error)
                null
            }
        }
    }

    /** Scoped to one search dialog and serializer pair. Never trust a filename or timestamp alone. */
    internal class SelectionMemo<H : Any, T : Any> {
        companion object { const val MAX_ROWS = 1280 }
        // A new cursor per search keeps admission independent of cancelled or concurrent queries.
        class Scan<H : Any, T : Any>(val memo: SelectionMemo<H, T>) {
            val buffer = ByteArray(2049)
            private var remaining = MAX_ROWS
            fun admit(): Boolean {
                if (remaining == 0) return false
                remaining--
                return true
            }
        }
        data class MemoRow<H, T>(val bytes: ByteArray, val owner: H, val value: T)
        private val rows = object : LinkedHashMap<String, MemoRow<H, T>>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MemoRow<H, T>>) =
                size > MAX_ROWS
        }
        fun find(id: String, bytes: ByteArray) = rows[id]?.takeIf { it.bytes.contentEquals(bytes) }
        fun store(id: String, bytes: ByteArray, owner: H, value: T) {
            rows[id] = MemoRow(bytes, owner, value)
        }
    }

    /** Select by a declared JSON projection before decoding the full DTO.
     * Both reads share the record lock; app writers cannot change ownership between them.
     * Unknown/corrupt ownership is an error, never evidence that a record is unrelated.
     */
    @OptIn(ExperimentalSerializationApi::class)
    internal suspend fun <T : Any, H : Any> loadEntityIfSelected(
        entityType: String,
        id: String,
        serializer: KSerializer<T>,
        selectionSerializer: KSerializer<H>,
        scan: SelectionMemo.Scan<H, T>? = null,
        select: (H) -> Boolean
    ): T? = mutexFor(entityType).withStorageAccess {
        withContext(Dispatchers.IO) {
            val file = entityFile(entityType, id)
            try {
                // Access to this dialog memo is serialized by the chat_messages storage lock.
                // Large records retain the streaming path. Never cache a prefix.
                val selection = openSerializedInput(file).use { input ->
                    if (scan == null || entityType != "chat_messages") {
                        return@use json.decodeFromStream(selectionSerializer, input)
                    }
                    val buffer = scan.buffer
                    var n = 0
                    while (n < buffer.size) {
                        val count = input.read(buffer, n, buffer.size - n)
                        if (count < 0) break
                        n += count
                    }
                    if (n == buffer.size) {
                        // Consume the prefix and remainder as one stream, without opening a probe file.
                        return@use json.decodeFromStream(selectionSerializer,
                            java.io.SequenceInputStream(buffer.inputStream(), input))
                    }
                    // Reuse the first bounded set of short rows. Never churn it with the scan tail.
                    val bytes = if (scan.admit()) buffer.copyOf(n) else null
                    val row = bytes?.let { scan.memo.find(id, it) }
                    val owner = row?.owner ?: json.decodeFromStream(selectionSerializer, buffer.inputStream(0, n))
                    currentCoroutineContext().ensureActive()
                    if (!select(owner)) return@withContext null
                    return@withContext row?.value ?: json.decodeFromStream(serializer, buffer.inputStream(0, n)).also {
                        if (bytes != null) scan.memo.store(id, bytes, owner, it)
                    }
                }
                currentCoroutineContext().ensureActive()
                if (select(selection)) decodeStoredJson(file, serializer) else null
            } catch (_: NoSuchFileException) {
                null
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                throw IOException("无法读取本地记录或确认归属", error)
            }
        }
    }

    /**
     * 加载所有同类实体
     */
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun <T : Any> loadAll(
        entityType: String,
        serializer: KSerializer<T>,
        requireComplete: Boolean = false
    ): List<T> = loadAllById(entityType, serializer, requireComplete).values.toList()

    @OptIn(ExperimentalSerializationApi::class)
    internal suspend fun <T : Any> loadAllById(
        entityType: String,
        serializer: KSerializer<T>,
        requireComplete: Boolean = false
    ): Map<String, T> = mutexFor(entityType).withStorageAccess {
        withContext(Dispatchers.IO) {
            val dir = entityDir(entityType)
            val entities = mutableMapOf<String, T>()
            val files = dir.listFiles { f -> f.extension == "json" }
            if (requireComplete && files == null) throw IOException("无法读取全部本地记录")
            files?.forEach { file ->
                try {
                    val entity = decodeStoredJson(file, serializer)
                    entities[file.nameWithoutExtension] = entity
                } catch (error: Exception) {
                    if (requireComplete) throw IOException("无法读取全部本地记录", error)
                }
            }

            // 初始化缓存
            val flow = getCacheFlow<T>(entityType)
            flow.value = entities

            entities
        }
    }

    /** 逐文件映射，不把完整实体放入通用缓存。适合大型实体列表摘要。 */
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun <T : Any, R> loadAllMapped(
        entityType: String,
        serializer: KSerializer<T>,
        transform: (T) -> R
    ): List<R> = mutexFor(entityType).withStorageAccess {
        withContext(Dispatchers.IO) {
            entityDir(entityType)
                .listFiles { file -> file.extension == "json" }
                .orEmpty()
                .mapNotNull { file ->
                    runCatching {
                        openSerializedInput(file).use { input ->
                            transform(json.decodeFromStream(serializer, input))
                        }
                    }.getOrNull()
                }
        }
    }

    /** 流式读取原始 JSON 文件；调用方可只提取摘要，避免反序列化大型内联资源。 */
    suspend fun <R> mapRawFilesUncached(
        entityType: String,
        requireComplete: Boolean = false,
        transform: (storageId: String, input: InputStream) -> R?
    ): List<R> = mutexFor(entityType).withStorageAccess {
        withContext(Dispatchers.IO) {
            val files = entityDir(entityType).listFiles { file -> file.extension == "json" }
            if (requireComplete && files == null) throw IOException("无法读取全部本地记录")
            files.orEmpty().mapNotNull { file ->
                try {
                    val result = openSerializedInput(file).use { input -> transform(file.nameWithoutExtension, input) }
                    if (requireComplete && result == null) throw IOException("本地记录内容不完整")
                    result
                } catch (error: Exception) {
                    if (requireComplete || error is kotlinx.coroutines.CancellationException) throw error
                    null
                }
            }
        }
    }

    /** 原样复制一个实体文件；用于旧版大型传输格式，避免先反序列化内联资源。 */
    suspend fun copyEntityRawUncached(
        entityType: String,
        id: String,
        output: OutputStream
    ) = mutexFor(entityType).withStorageAccess {
        withContext(Dispatchers.IO) {
            val file = entityFile(entityType, id)
            require(file.isFile) { "实体文件不存在：$entityType/$id" }
            file.inputStream().buffered().use { input -> input.copyTo(output, 64 * 1024) }
            output.flush()
        }
    }

    /** 逐文件筛选，不把完整实体集合放入通用缓存。适合大型实体查询。 */
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun <T : Any> queryUncached(
        entityType: String,
        serializer: KSerializer<T>,
        predicate: (T) -> Boolean
    ): List<T> = mutexFor(entityType).withStorageAccess {
        withContext(Dispatchers.IO) {
            val matches = mutableListOf<T>()
            entityDir(entityType)
                .listFiles { file -> file.extension == "json" }
                .orEmpty()
                .forEach { file ->
                    val entity = try {
                        openSerializedInput(file).use { input ->
                            json.decodeFromStream(serializer, input)
                        }
                    } catch (_: Exception) {
                        return@forEach
                    }
                    if (predicate(entity)) matches.add(entity)
                }
            matches
        }
    }

    /** 逐文件处理大型实体，不构造结果列表。action 不得回调同 entityType 的存储方法。 */
    suspend fun <T : Any> forEachUncached(
        entityType: String,
        serializer: KSerializer<T>,
        predicate: (T) -> Boolean = { true },
        requireCompleteRead: Boolean = false,
        skipMalformedRecords: Boolean = false,
        action: suspend (T) -> Unit
    ) = mutexFor(entityType).withStorageAccess {
        withContext(Dispatchers.IO) {
            val files = entityDir(entityType).listFiles { file -> file.extension == "json" }
            check(!requireCompleteRead || files != null) { "无法读取 $entityType 文件目录" }
            for (file in files.orEmpty()) {
                val entity = try {
                    openSerializedInput(file).use { input ->
                        @OptIn(ExperimentalSerializationApi::class)
                        json.decodeFromStream(serializer, input)
                    }
                } catch (error: Exception) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    if (requireCompleteRead && !(skipMalformedRecords && error is SerializationException)) throw error
                    continue
                }
                if (predicate(entity)) action(entity)
            }
        }
    }

    /** 先按存储 ID 前缀筛文件，再逐个反序列化；不建立通用缓存。 */
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun <T : Any, R> mapByIdPrefixUncached(
        entityType: String,
        prefix: String,
        serializer: KSerializer<T>,
        transform: (T) -> R
    ): List<R> = mutexFor(entityType).withStorageAccess {
        withContext(Dispatchers.IO) {
            entityDir(entityType)
                .listFiles { file ->
                    file.extension == "json" && file.nameWithoutExtension.startsWith(prefix)
                }
                .orEmpty()
                .mapNotNull { file ->
                    runCatching {
                        openSerializedInput(file).use { input ->
                            transform(json.decodeFromStream(serializer, input))
                        }
                    }.getOrNull()
                }
        }
    }

    /** 按明确存储 ID 读取一批实体；结果顺序与 ids 一致。 */
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun <T : Any> loadByIdsUncached(
        entityType: String,
        ids: List<String>,
        serializer: KSerializer<T>
    ): List<T> = mutexFor(entityType).withStorageAccess {
        withContext(Dispatchers.IO) {
            ids.mapNotNull { id ->
                val file = entityFile(entityType, id)
                if (!file.isFile) return@mapNotNull null
                runCatching {
                    decodeStoredJson(file, serializer)
                }.getOrNull()
            }
        }
    }

    /** 文件集合轻量签名。只读文件元数据，不反序列化正文。 */
    suspend fun fileSetSignatureByIdPrefix(
        entityType: String,
        prefix: String
    ): FileSetSignature = mutexFor(entityType).withStorageAccess {
        withContext(Dispatchers.IO) {
            val files = entityDir(entityType)
                .listFiles { file ->
                    file.extension == "json" && file.nameWithoutExtension.startsWith(prefix)
                }
                .orEmpty()
                .sortedBy { it.name }
            var fingerprint = 1_125_899_906_842_597L
            files.forEach { file ->
                fingerprint = fingerprint * 31L + file.name.hashCode().toLong()
                fingerprint = fingerprint * 31L + file.length()
                fingerprint = fingerprint * 31L + file.lastModified()
            }
            FileSetSignature(files.size, fingerprint)
        }
    }

    /** 保存大型实体，但不长期保留其完整对象。 */
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun <T : Any> saveEntityUncached(
        entityType: String,
        id: String,
        entity: T,
        serializer: KSerializer<T>
    ) = mutateEntities(entityType, changedIds = { setOf(id) }) {
        withContext(Dispatchers.IO) {
            writeJsonFile(entityFile(entityType, id), entity, serializer)
        }
    }

    /** 批量保存大型实体，但不把完整对象放入通用缓存。 */
    suspend fun <T : Any> saveAllUncached(
        entityType: String,
        entities: Map<String, T>,
        serializer: KSerializer<T>
    ) = mutateEntities(entityType, changedIds = { entities.keys.toSet() }) {
        withContext(Dispatchers.IO) {
            entities.forEach { (id, entity) ->
                writeJsonFile(entityFile(entityType, id), entity, serializer)
            }
        }
    }

    /** 暂存并切换一批实体，失败时恢复旧文件；成功后只发布一次缓存变更。null 表示删除。 */
    suspend fun <T : Any> applyEntityChanges(
        entityType: String,
        changes: Map<String, T?>,
        serializer: KSerializer<T>,
        cache: Boolean = true
    ) = mutateEntities(entityType, changedIds = { changes.keys.toSet() }) {
        if (changes.isEmpty()) return@mutateEntities
        val mutations = changes.toMap()
        withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
            val directory = entityDir(entityType).canonicalFile
            mutations.keys.forEach { id ->
                require(id.isNotBlank() && File(directory, "$id.json").canonicalFile.parentFile == directory) {
                    "非法实体存储 ID：$id"
                }
            }
            replaceMatchingFilesStreamingLocked(
                entityType = entityType,
                serializer = serializer,
                currentMatches = { file -> file.nameWithoutExtension in mutations },
                producer = { emit ->
                    mutations.forEach { (id, entity) -> if (entity != null) emit(id, entity) }
                }
            )
            if (cache) {
                val flow = getCacheFlow<T>(entityType)
                val next = flow.value.toMutableMap()
                mutations.forEach { (id, entity) ->
                    if (entity == null) next.remove(id) else next[id] = entity
                }
                flow.value = next
            }
        }
    }

    /** Transform selected large records one at a time, then atomically switch their files. */
    internal suspend fun <T : Any> transformEntitiesStreamingUncached(
        entityType: String,
        ids: Set<String>,
        serializer: KSerializer<T>,
        transform: (id: String, current: T?) -> T?
    ) = mutateEntities(entityType, changedIds = { ids.toSet() }) {
        val directory = entityDir(entityType).canonicalFile
        replaceMatchingFilesStreamingLocked(
            entityType, serializer, currentMatches = { it.nameWithoutExtension in ids },
            producer = { emit ->
                for (id in ids) {
                    val file = File(directory, "$id.json").canonicalFile
                    require(id.isNotBlank() && file.parentFile == directory) { "非法实体存储 ID：$id" }
                    val current = try {
                        decodeStoredJson(file, serializer)
                    } catch (_: NoSuchFileException) {
                        null
                    }
                    transform(id, current)?.let { emit(id, it) }
                }
            }
        )
    }

    /**
     * 先把替代实体逐条写入暂存目录，再一次切换指定前缀的文件。
     * 生产或切换失败时保留原文件，不在内存中构造完整实体 Map。
     */
    suspend fun <T : Any> replaceByIdPrefixStreamingUncached(
        entityType: String,
        prefix: String,
        serializer: KSerializer<T>,
        producer: suspend (emit: suspend (storageId: String, entity: T) -> Unit) -> Unit
    ): Int = mutateEntities(entityType) {
        replaceMatchingFilesStreamingLocked(
            entityType = entityType,
            serializer = serializer,
            currentMatches = { file -> file.nameWithoutExtension.startsWith(prefix) },
            producer = producer
        )
    }

    /** 与前缀替换相同，但旧文件按实体内容筛选；适合 ID 不带会话前缀的数据。 */
    suspend fun <T : Any> replaceWhereStreamingUncached(
        entityType: String,
        serializer: KSerializer<T>,
        predicate: (T) -> Boolean,
        producer: suspend (emit: suspend (storageId: String, entity: T) -> Unit) -> Unit
    ): Int = mutateEntities(entityType) {
        replaceMatchingFilesStreamingLocked(
            entityType = entityType,
            serializer = serializer,
            currentMatches = { file ->
                try {
                    file.inputStream().buffered().use { input ->
                        @OptIn(ExperimentalSerializationApi::class)
                        predicate(json.decodeFromStream(serializer, input))
                    }
                } catch (error: Exception) {
                    if (SaveSlotRestoreJournal.recording || error is kotlinx.coroutines.CancellationException) throw error
                    false
                }
            },
            producer = producer
        )
    }

    private suspend fun <T : Any> replaceMatchingFilesStreamingLocked(
        entityType: String,
        serializer: KSerializer<T>,
        currentMatches: (File) -> Boolean,
        producer: suspend (emit: suspend (storageId: String, entity: T) -> Unit) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        val directory = entityDir(entityType).canonicalFile
        val transactionId = UUID.randomUUID().toString()
        val staging = File(directory, ".replace-$transactionId").canonicalFile
        val backup = File(directory, ".backup-$transactionId").canonicalFile
        require(staging.parentFile == directory && backup.parentFile == directory)
        SaveSlotRestoreJournal.recordEntityStaging(staging)
        SaveSlotRestoreJournal.recordEntityStaging(backup)
        check(staging.mkdirs()) { "无法创建实体暂存目录" }
        val emittedIds = mutableSetOf<String>()
        var count = 0
        var preserveBackup = false
        try {
            producer { storageId, entity ->
                require(storageId.isNotBlank()) { "实体存储 ID 不能为空" }
                check(emittedIds.add(storageId)) { "实体存储 ID 重复：$storageId" }
                val target = File(staging, "$storageId.json").canonicalFile
                require(target.parentFile == staging) { "非法实体存储 ID：$storageId" }
                writeJsonFile(target, entity, serializer)
                count++
            }

            val existing = directory.listFiles { file -> file.isFile && file.extension == "json" && currentMatches(file) }
            if (SaveSlotRestoreJournal.recording && existing == null) throw IOException("无法读取 $entityType 文件目录")
            val currentFiles = existing.orEmpty()
            check(backup.mkdirs()) { "无法创建实体备份目录" }
            val stagedFiles = requireNotNull(staging.listFiles { file -> file.isFile && file.extension == "json" })
            if (SaveSlotRestoreJournal.recording) {
                val replacedNames = currentFiles.mapTo(hashSetOf(), File::getName)
                check(stagedFiles.none { file ->
                    file.name !in replacedNames && !Files.notExists(File(directory, file.name).toPath(), LinkOption.NOFOLLOW_LINKS)
                }) { "读档实体 ID 与其他记录冲突" }
            }
            currentFiles.forEach(SaveSlotRestoreJournal::captureEntityChange)
            stagedFiles.forEach { SaveSlotRestoreJournal.captureEntityChange(File(directory, it.name)) }
            val installed = mutableListOf<File>()
            try {
                currentFiles.forEach { file ->
                    Files.move(file.toPath(), File(backup, file.name).toPath())
                }
                stagedFiles.forEach { file ->
                    val target = File(directory, file.name)
                    Files.move(file.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    installed += target
                }
            } catch (error: Throwable) {
                installed.forEach(File::delete)
                try {
                    backup.listFiles().orEmpty().forEach { file ->
                        Files.move(file.toPath(), File(directory, file.name).toPath(), StandardCopyOption.REPLACE_EXISTING)
                    }
                } catch (restoreError: Throwable) {
                    preserveBackup = true
                    error.addSuppressed(restoreError)
                }
                throw error
            }
            backup.deleteRecursively()
            count
        } finally {
            staging.deleteRecursively()
            if (!preserveBackup) backup.deleteRecursively()
        }
    }

    /** Only return true when the path is known to be absent. */
    suspend fun isEntityFileMissing(entityType: String, id: String): Boolean =
        mutexFor(entityType).withStorageAccess {
            withContext(Dispatchers.IO) {
                Files.notExists(entityFile(entityType, id).toPath(), LinkOption.NOFOLLOW_LINKS)
            }
        }

    /** 删除未进入通用缓存的大型实体。 */
    suspend fun deleteEntityUncached(entityType: String, id: String, requireSuccessfulDelete: Boolean = false) =
        mutateEntities(entityType, changedIds = { setOf(id) }) {
            withContext(Dispatchers.IO) {
                deleteFile(entityFile(entityType, id), requireSuccessfulDelete)
            }
        }

    @OptIn(ExperimentalSerializationApi::class)
    internal suspend fun <T : Any> deleteUncachedIfUnchanged(
        entityType: String, id: String, expected: T, serializer: KSerializer<T>
    ) = mutateEntities(entityType) {
        withContext(Dispatchers.IO) {
            val file = entityFile(entityType, id)
            val current = try {
                openSerializedInput(file).use { json.decodeFromStream(serializer, it) }
            } catch (_: NoSuchFileException) {
                return@withContext
            }
            if (current == expected) deleteFile(file, requireSuccess = true)
        }
    }

    /** 逐文件删除大型实体，不创建或更新通用缓存。 */
    suspend fun <T : Any> deleteWhereUncached(
        entityType: String,
        serializer: KSerializer<T>,
        requireSuccessfulDelete: Boolean = false,
        predicate: (T) -> Boolean
    ): Int = mutateEntities(entityType) {
        withContext(Dispatchers.IO) {
            val files = entityDir(entityType).listFiles { file -> file.extension == "json" }
            val strict = requireSuccessfulDelete || SaveSlotRestoreJournal.recording
            check(!strict || files != null) { "无法读取 $entityType 文件目录" }
            files
                .orEmpty()
                .count { file ->
                    val matches = try {
                        openSerializedInput(file).use { input ->
                            @OptIn(ExperimentalSerializationApi::class)
                            predicate(json.decodeFromStream(serializer, input))
                        }
                    } catch (error: Exception) {
                        if (strict || error is kotlinx.coroutines.CancellationException) throw error
                        false
                    }
                    matches && deleteFile(file, strict)
                }
        }
    }

    /**
     * 删除实体
     */
    suspend fun <T : Any> deleteEntity(
        entityType: String, id: String, requireSuccess: Boolean = false
    ) = deleteEntityWithPublication<T>(entityType, id, requireSuccess)

    internal suspend fun <T : Any> deleteEntityWithPublication(
        entityType: String, id: String, requireSuccess: Boolean = false,
        onRemoved: (() -> Unit)? = null
    ) = mutateEntities(entityType) {
        withContext(Dispatchers.IO) {
            val caller = currentCoroutineContext()
            val file = entityFile(entityType, id)
            try {
                deleteFile(file, requireSuccess) { caller.ensureActive() }
            } catch (error: IOException) {
                throw IOException("删除本地记录失败", error)
            }

            onRemoved?.invoke()
            // 更新缓存
            val flow = getCacheFlow<T>(entityType)
            flow.value = flow.value - id
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    internal suspend fun <T : Any> deleteEntityWhen(
        entityType: String, id: String, serializer: KSerializer<T>, matches: (T) -> Boolean
    ): Boolean = deleteEntityWhenWithPublication(entityType, id, serializer, matches)

    @OptIn(ExperimentalSerializationApi::class)
    internal suspend fun <T : Any> deleteEntityWhenWithPublication(
        entityType: String, id: String, serializer: KSerializer<T>, matches: (T) -> Boolean,
        onRemoved: (() -> Unit)? = null
    ): Boolean = mutateEntities(entityType) {
        withContext(Dispatchers.IO) {
            val caller = currentCoroutineContext()
            caller.ensureActive()
            val file = entityFile(entityType, id)
            val value = try {
                openSerializedInput(file).use { json.decodeFromStream(serializer, it) }
            } catch (_: NoSuchFileException) {
                null
            }
            if (value != null && !matches(value)) return@withContext false
            caller.ensureActive()
            if (value != null) deleteFile(file, requireSuccess = true) { caller.ensureActive() }
            onRemoved?.invoke()
            val flow = getCacheFlow<T>(entityType)
            flow.value = flow.value - id
            true
        }
    }

    /** 按存储 ID 前缀批量删除，不反序列化实体。 */
    suspend fun <T : Any> deleteByIdPrefix(entityType: String, prefix: String): Int =
        mutateEntities(entityType) {
            withContext(Dispatchers.IO) {
                val deletedIds = entityDir(entityType)
                    .listFiles { file ->
                        file.extension == "json" && file.nameWithoutExtension.startsWith(prefix)
                    }
                    .orEmpty()
                    .mapNotNull { file -> file.nameWithoutExtension.takeIf { deleteFile(file) } }

                if (deletedIds.isNotEmpty()) {
                    val flow = getCacheFlow<T>(entityType)
                    flow.value = flow.value - deletedIds.toSet()
                }
                deletedIds.size
            }
        }

    /** 单次扫描、单次缓存更新地批量删除匹配实体。 */
    suspend fun <T : Any> deleteWhere(
        entityType: String,
        serializer: KSerializer<T>,
        predicate: (T) -> Boolean
    ): Int = mutateEntities(entityType) {
        withContext(Dispatchers.IO) {
            val deletedIds = entityDir(entityType)
                .listFiles { file -> file.extension == "json" }
                .orEmpty()
                .mapNotNull { file ->
                    val matches = try {
                        file.inputStream().buffered().use { input ->
                            @OptIn(ExperimentalSerializationApi::class)
                            predicate(json.decodeFromStream(serializer, input))
                        }
                    } catch (error: Exception) {
                        if (SaveSlotRestoreJournal.recording || error is kotlinx.coroutines.CancellationException) throw error
                        false
                    }
                    file.nameWithoutExtension.takeIf { matches && deleteFile(file) }
                }

            if (deletedIds.isNotEmpty()) {
                val flow = getCacheFlow<T>(entityType)
                flow.value = flow.value - deletedIds.toSet()
            }
            deletedIds.size
        }
    }

    /**
     * 检查实体是否存在
     */
    suspend fun exists(entityType: String, id: String): Boolean =
        withContext(Dispatchers.IO) {
            entityFile(entityType, id).exists()
        }

    /**
     * 获取实体列表的响应式Flow
     * 仅观察内存缓存；调用方须通过 loadAll 显式加载完整磁盘数据。
     * 首次加载前缓存可能为空，或仅包含本次进程已保存的实体。
     */
    fun <T : Any> observeAll(
        entityType: String,
        serializer: KSerializer<T>
    ): Flow<List<T>> {
        val flow = getCacheFlow<T>(entityType)
        return flow.map { it.values.toList() }
    }

    /**
     * 保存单例实体（如AppSettings、PlayerSetting）
     */
    suspend fun <T : Any> saveSingleton(
        entityType: String,
        entity: T,
        serializer: KSerializer<T>
    ) = mutateEntities(entityType) {
        withContext(Dispatchers.IO) {
            val file = singletonFile(entityType)
            val validated = validatedSingletons[entityType]
            val canReuse = validated?.first === serializer && try {
                validated.second == fileStamp(file) &&
                    Files.newInputStream(file.toPath()).use { true }
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
            // First write and externally changed files must pass the existing typed read guard.
            if (!canReuse) readSingletonOrThrow(entityType, serializer)
            writeJsonFile(file, entity, serializer)
            rememberValidatedSingleton(entityType, file, serializer)
        }
    }

    /**
     * 加载单例实体。仅文件不存在时返回 null；损坏和读取失败显式抛出并保留原文件。
     */
    suspend fun <T : Any> loadSingleton(
        entityType: String,
        serializer: KSerializer<T>
    ): T? = mutexFor(entityType).withStorageAccess {
        withContext(Dispatchers.IO) {
            readSingletonOrThrow(entityType, serializer)
        }
    }

    private fun <T : Any> readSingletonOrThrow(entityType: String, serializer: KSerializer<T>): T? {
        val file = singletonFile(entityType)
        val result = readSingleton(file, serializer)
        val failure = when (result) {
            is SingletonReadResult.Corrupt -> SingletonReadException(entityType, true, result.cause)
            is SingletonReadResult.ReadError -> SingletonReadException(entityType, false, result.cause)
            else -> null
        }
        if (failure != null) {
            validatedSingletons.remove(entityType)
            failedSingletonReaders[entityType] = {
                loadSingleton(entityType, serializer)
                Unit
            }
            _singletonReadFailures.update { it + (entityType to failure) }
            throw failure
        }
        _singletonReadFailures.update { it - entityType }
        failedSingletonReaders.remove(entityType)
        if (result is SingletonReadResult.Valid) rememberValidatedSingleton(entityType, file, serializer)
        else validatedSingletons.remove(entityType)
        return (result as? SingletonReadResult.Valid)?.value
    }

    private fun rememberValidatedSingleton(entityType: String, file: File, serializer: KSerializer<*>) {
        val stamp = runCatching { fileStamp(file) }.getOrNull()
        if (stamp == null) validatedSingletons.remove(entityType)
        else validatedSingletons[entityType] = serializer to stamp
    }

    private fun openSerializedInput(file: File): InputStream {
        val largeStudioData = file.parentFile?.name == "novelai_generation_history" ||
            file.nameWithoutExtension in setOf("novelai_studio_draft", "novelai_studio_history_undo", "novelai_studio_guidance_checkpoint")
        return if (largeStudioData && file.isFile) {
            inlinePayloads.openCompactJson(file)
        } else Files.newInputStream(file.toPath()).buffered()
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun <T : Any> decodeStoredJson(file: File, serializer: KSerializer<T>): T =
        openSerializedInput(file).use { input ->
            val value = json.decodeFromStream(serializer, input)
            if (input is NovelAiInlinePayloadStore.CompactInput && !SaveSlotRestoreJournal.recording) {
                try {
                    input.install()
                } catch (error: IOException) {
                    System.err.println("Studio legacy Vibe migration: ${error.message}")
                }
            }
            value
        }

    @OptIn(ExperimentalSerializationApi::class)
    private fun <T : Any> readSingleton(file: File, serializer: KSerializer<T>): SingletonReadResult<T> {
        return try {
            SingletonReadResult.Valid(decodeStoredJson(file, serializer))
        } catch (_: NoSuchFileException) {
            return SingletonReadResult.Missing
        } catch (error: IOException) {
            return SingletonReadResult.ReadError(error)
        } catch (error: SecurityException) {
            return SingletonReadResult.ReadError(IOException("无法访问本地文件", error))
        } catch (error: SerializationException) {
            SingletonReadResult.Corrupt(error)
        } catch (error: IllegalArgumentException) {
            SingletonReadResult.Corrupt(error)
        }
    }

    /** 重新读取发生过错误的文件；不会删除、修复或重置它们。 */
    suspend fun retryFailedSingletonReads() {
        failedSingletonReaders.values.toList().forEach { read -> read() }
    }

    /** 按存储 ID 前缀删除大型实体，不创建或更新通用缓存。 */
    suspend fun deleteByIdPrefixUncached(entityType: String, prefix: String): Int =
        mutateEntities(entityType) {
            withContext(Dispatchers.IO) {
            val files = entityDir(entityType).listFiles { file ->
                file.extension == "json" && file.nameWithoutExtension.startsWith(prefix)
            } ?: throw IOException("无法读取 $entityType 文件目录")
            files.count { deleteFile(it, requireSuccess = true) }
            }
        }

    /** 删除不再使用的单例派生数据。 */
    suspend fun deleteSingleton(entityType: String): Boolean = mutateEntities(entityType) {
        withContext(Dispatchers.IO) {
            singletonFile(entityType).delete().also { deleted ->
                if (deleted) {
                    validatedSingletons.remove(entityType)
                    failedSingletonReaders.remove(entityType)
                    _singletonReadFailures.update { it - entityType }
                }
            }
        }
    }

    /**
     * 按条件查询实体
     */
    suspend fun <T : Any> query(
        entityType: String,
        serializer: KSerializer<T>,
        predicate: (T) -> Boolean
    ): List<T> {
        return loadAll(entityType, serializer).filter(predicate)
    }

    /**
     * 逐文件保存实体，不承诺整批事务。失败时保留已完成的写入并同步其缓存；
     * 需要跨文件提交/恢复的调用方必须使用业务层 journal。
     */
    suspend fun <T : Any> saveAll(
        entityType: String,
        entities: Map<String, T>,
        serializer: KSerializer<T>
    ) = mutateEntities(entityType) {
        withContext(Dispatchers.IO) {
            val saved = mutableMapOf<String, T>()
            try {
                entities.forEach { (id, entity) ->
                    writeJsonFile(entityFile(entityType, id), entity, serializer)
                    saved[id] = entity
                }
            } finally {
                if (saved.isNotEmpty()) {
                    val flow = getCacheFlow<T>(entityType)
                    flow.value = flow.value + saved
                }
            }
        }
    }

    /**
     * 删除某类型全部实体
     */
    suspend fun <T : Any> deleteAll(entityType: String) = mutateEntities(entityType) {
        withContext(Dispatchers.IO) {
            entityDir(entityType).listFiles()?.forEach { it.delete() }
            val flow = getCacheFlow<T>(entityType)
            flow.value = emptyMap()
        }
    }
}
