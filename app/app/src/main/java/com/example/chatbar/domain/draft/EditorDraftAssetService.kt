package com.example.chatbar.domain.draft

import android.content.Context
import android.net.Uri
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.repository.EditorDraftRepository
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.domain.card.assetPaths
import com.example.chatbar.data.local.entity.DocumentInfo
import com.example.chatbar.data.local.entity.EditorDraft
import com.example.chatbar.data.local.entity.EditorDraftType
import com.example.chatbar.domain.backup.LocalDataMaintenance
import com.example.chatbar.domain.backup.BackupDataRegistry
import java.io.File
import java.nio.file.Files
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.LinkOption
import java.nio.file.SimpleFileVisitor
import java.nio.file.FileVisitResult
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.Path
import java.util.UUID
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

class EditorDraftAssetService(
    private val context: Context,
    private val storage: JsonFileStorage = JsonFileStorage(context),
) {
    private val modalJson = Json { ignoreUnknownKeys = true }

    fun isDraftAsset(path: String?): Boolean =
        !path.isNullOrBlank() && runCatching {
            File(path).canonicalFile.toPath().startsWith(draftRoot().canonicalFile.toPath())
        }.getOrDefault(false)

    suspend fun copyImageToDraft(draftSessionId: String, uri: Uri, extension: String): String =
        copyUriToDraft(draftSessionId, uri, "img_${UUID.randomUUID()}.$extension")

    suspend fun writeDocumentToDraft(draftSessionId: String, fileName: String, content: String): String =
        writeDraftFile(draftSessionId, fileName) { it.writeText(content) }

    /** Publish only a fully written new file. The callback performs file IO, not repository mutations. */
    internal suspend fun writeDraftFile(draftSessionId: String, fileName: String, write: (File) -> Unit): String =
        withContext(Dispatchers.IO) {
            LocalDataMaintenance.access {
                DraftAssetContentAccess.withSessions(listOf(draftDir(draftSessionId).canonicalFile.toPath())) {
                    val file = uniqueDraftFile(draftSessionId, fileName)
                    check(file.createNewFile()) { "草稿文件已存在" }
                    try {
                        write(file)
                        file.absolutePath
                    } catch (error: Throwable) {
                        // This new path has not been returned to an owner yet.
                        file.delete()
                        throw error
                    }
                }
            }
        }

    suspend fun copyDocumentToDraft(draftSessionId: String, uri: Uri, fileName: String): String =
        copyUriToDraft(draftSessionId, uri, fileName)

    fun newDraftFile(draftSessionId: String, fileName: String): File =
        uniqueDraftFile(draftSessionId, fileName)

    suspend fun stageExistingFile(draftSessionId: String, path: String, fallbackName: String): String {
        val source = File(path)
        return writeDraftFile(draftSessionId, source.name.takeIf { it.isNotBlank() } ?: fallbackName) { file ->
            if (source.exists()) source.copyTo(file, overwrite = true) else file.writeText("")
        }
    }

    suspend fun materializeCharacterAssets(card: CharacterCard): CharacterCard =
        withContext(Dispatchers.IO) {
        com.example.chatbar.domain.backup.LocalDataMaintenance.access {
            val paths = mutableMapOf<String, String?>()
            fun image(path: String?): String? = path?.let {
                val sourceKey = draftSourceFile(it)?.path ?: it
                paths.getOrPut(sourceKey) { materializeFile(it, "images") }
            }
            card.copy(
                avatar = image(card.avatar),
                chatBackground = image(card.chatBackground),
                chatBackgroundImages = card.chatBackgroundImages.mapNotNull(::image).distinct(),
                characters = card.characters.map { character ->
                    character.copy(appearanceImage = image(character.appearanceImage))
                },
                customDocuments = card.customDocuments.map { doc ->
                    doc.copy(filePath = materializeFile(doc.filePath, "documents") ?: doc.filePath)
                }
            )
        }
    }

    suspend fun deleteDraft(draftSessionId: String) = withContext(Dispatchers.IO) {
        com.example.chatbar.domain.backup.LocalDataMaintenance.access {
            val directory = draftDir(draftSessionId).canonicalFile.toPath()
            DraftAssetContentAccess.withSessions(listOf(directory)) { directory.toFile().deleteRecursively() }
        }
    }

    // Only device-local root metadata is serialized globally. A full content
    // proof must not hold a lock needed by another editor's retirement request.
    private val retirementRootMutex = kotlinx.coroutines.sync.Mutex()

    // These device-local control rows are deliberately not archive entities. Restoring
    // content must not restore an old device's authority to delete that content.
    private val retirementType = ".draft_asset_retirements"
    private val retirementRootType = ".draft_asset_retirement_root"

    private fun checkedRoot(): Path {
        val root = context.filesDir.canonicalFile.toPath().resolve("draft_assets")
        check(draftRoot().canonicalFile.toPath() == root && Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            "草稿资源根目录无效"
        }
        return root
    }

    // Use the registry for format validation only. Keep the visible absolute spelling
    // so deletionPath can still compare it with the canonical target before freezing.
    internal fun declaredCardFilePath(reference: String): String? {
        val files = context.filesDir
        BackupDataRegistry.canonicalLocalMediaPath(files, reference) ?: return null
        return when {
            reference.startsWith("file:") -> File(java.net.URI(reference)).absolutePath
            File(reference).isAbsolute -> reference
            else -> File(files, reference).absolutePath
        }
    }

    private fun deletionPath(value: String, root: Path): Path? {
        val original = File(value)
        if (!original.isAbsolute) return null
        val visible = original.absoluteFile.toPath().normalize()
        val visibleRoot = draftRoot().absoluteFile.toPath().normalize()
        val expected = when {
            visible.startsWith(root) -> visible
            visible.startsWith(visibleRoot) -> root.resolve(visibleRoot.relativize(visible))
            else -> return null
        }
        return expected.takeIf {
            it != root && original.canonicalFile.toPath() == it && it.toFile().canonicalFile.toPath() == it
        }
    }

    private fun sessionDirectory(session: String, root: Path): Path = root.resolve(safeName(session)).also {
        check(it.parent == root && it.toFile().canonicalFile.toPath() == it) { "草稿资源目录无效" }
    }

    private fun parents(path: Path, root: Path): List<Path> = generateSequence(path.parent) { it.parent }
        .takeWhile { it != root && it.startsWith(root) }.toList()

    private suspend fun retirementRoot(root: Path): DraftRetirementRoot {
        val previous = storage.loadEntity(retirementRootType, "root", DraftRetirementRoot.serializer(), requireReadable = true)
        if (previous != null) {
            val marker = root.resolve(previous.marker)
            check(marker.parent == root && previous.marker.startsWith(".retirement-")) { "草稿回收标记无效" }
            if (Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) && marker.toFile().canonicalFile.toPath() == marker &&
                marker.toFile().readText() == previous.epoch) return previous
        }
        val next = DraftRetirementRoot(".retirement-${UUID.randomUUID()}", UUID.randomUUID().toString())
        // CREATE_NEW does not overwrite a user file, even at this randomly chosen name.
        Files.write(root.resolve(next.marker), next.epoch.toByteArray(Charsets.UTF_8), java.nio.file.StandardOpenOption.CREATE_NEW)
        storage.saveEntity(retirementRootType, "root", next, DraftRetirementRoot.serializer())
        return next
    }

    private data class FileProof(
        val version: DraftRetirementVersion,
        val modifiedAt: java.nio.file.attribute.FileTime,
        val fileKey: Any?,
    )

    private fun fileVersion(path: Path): DraftRetirementVersion? = fileProof(path)?.version

    private fun fileProof(path: Path): FileProof? {
        val attributes = try {
            Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        } catch (_: java.nio.file.NoSuchFileException) { return null }
        check(attributes.isRegularFile && path.toFile().canonicalFile.toPath() == path) { "草稿资源文件已变化" }
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        path.toFile().inputStream().buffered().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val after = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        check(after.isRegularFile && attributes.size() == after.size() &&
            attributes.lastModifiedTime() == after.lastModifiedTime() && attributes.fileKey() == after.fileKey()) {
            "草稿资源文件已变化"
        }
        return FileProof(DraftRetirementVersion(after.size(), after.lastModifiedTime().toMillis(),
            digest.digest().joinToString("") { "%02x".format(it) }, after.fileKey()?.toString()),
            after.lastModifiedTime(), after.fileKey())
    }

    // Managed writers hold the same session lease from allocation through publication.
    // Under that lease the final owner-locked check needs only bounded identity/stat IO;
    // the full SHA still precedes it and still has to match the frozen request.
    private fun matchesProof(path: Path, proof: FileProof?): Boolean {
        if (proof == null) return Files.notExists(path, LinkOption.NOFOLLOW_LINKS)
        val attributes = try {
            Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        } catch (_: java.nio.file.NoSuchFileException) { return false }
        return attributes.isRegularFile && attributes.size() == proof.version.size &&
            attributes.lastModifiedTime() == proof.modifiedAt && attributes.fileKey() == proof.fileKey &&
            path.toFile().canonicalFile.toPath() == path
    }

    private fun contentSessions(root: Path, paths: Collection<Path>): List<Path> = paths.map { path ->
        check(path != root && path.startsWith(root)) { "草稿资源路径无效" }
        root.resolve(root.relativize(path).getName(0))
    }

    /** Freeze and persist a retry before deleting its draft/card owner. No content is deleted here. */
    internal suspend fun prepareRetirement(
        sessions: List<String> = emptyList(), files: Set<String> = emptySet(),
        requireFileDeletion: Boolean = false, originKey: String? = null, discardedDraft: EditorDraft? = null,
    ): String = withContext(Dispatchers.IO) {
        LocalDataMaintenance.access {
            prepareRetirementRequest(sessions, files, requireFileDeletion, originKey, discardedDraft).id
        }
    }

    private suspend fun prepareRetirementRequest(
        sessions: List<String>, files: Set<String>, requireFileDeletion: Boolean,
        originKey: String?, discardedDraft: EditorDraft?,
    ): DraftAssetRetirement {
        val root = checkedRoot()
        val identity = retirementRootMutex.withLock { retirementRoot(root) }
        val marker = root.resolve(identity.marker)
        val explicit = files.mapNotNull { value -> deletionPath(value, root)?.let { it to value } }
            .filter { it.first != marker }.groupBy({ it.first }, { it.second })
        return DraftAssetContentAccess.withSessions(contentSessions(root,
            explicit.keys + sessions.distinct().map { sessionDirectory(it, root) })) {
            val directories = linkedSetOf<Path>()
            val prunable = linkedSetOf<Path>()
            val candidates = linkedSetOf<Path>()
            fun include(path: Path) { candidates.add(path); directories.addAll(parents(path, root)) }
            for (path in explicit.keys) {
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                    directories.add(path); directories.addAll(parents(path, root))
                } else include(path)
            }
            for (directory in sessions.distinct().map { sessionDirectory(it, root) }) {
                if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) continue
                Files.walkFileTree(directory, object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                        check(dir.toFile().canonicalFile.toPath() == dir) { "草稿资源目录已变化" }
                        directories.add(dir); prunable.add(dir)
                        return FileVisitResult.CONTINUE
                    }
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (!attrs.isSymbolicLink) include(file)
                        return FileVisitResult.CONTINUE
                    }
                })
            }
            val request = DraftAssetRetirement(
                id = UUID.randomUUID().toString(), epoch = identity.epoch,
                files = candidates.map { DraftRetirementFile(it.toString(), explicit[it].orEmpty(), fileVersion(it)) },
                directories = directories.sortedBy { it.nameCount }.map {
                    DraftRetirementDirectory(it.toString(), explicit[it].orEmpty(), it in prunable,
                        if (Files.exists(it, LinkOption.NOFOLLOW_LINKS)) Files.readAttributes(it, BasicFileAttributes::class.java,
                            LinkOption.NOFOLLOW_LINKS).fileKey()?.toString() else null)
                },
                requireFileDeletion = requireFileDeletion, originKey = originKey,
                discardedDraftId = discardedDraft?.id,
                discardedDraftFingerprint = discardedDraft?.let(::draftFingerprint),
            )
            storage.saveEntityUncached(retirementType, request.id, request, DraftAssetRetirement.serializer())
            request
        }
    }

    private fun draftFingerprint(draft: EditorDraft): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(storage.json.encodeToString(EditorDraft.serializer(), draft).toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    internal suspend fun cancelRetirement(id: String) = withContext(Dispatchers.IO) {
        LocalDataMaintenance.access {
            DraftAssetContentAccess.withRequest(context.filesDir.canonicalFile.toPath(), id) {
                storage.deleteEntityUncached(retirementType, id, requireSuccessfulDelete = true)
            }
        }
    }

    internal suspend fun completeRetirement(id: String, remainingDrafts: List<EditorDraft>, originKey: String? = null): Set<String> =
        completeRetirement(id, remainingDrafts, null, originKey)

    internal suspend fun completeRetirement(id: String, drafts: EditorDraftRepository, originKey: String? = null): Set<String> =
        completeRetirement(id, emptyList(), drafts, originKey)

    private suspend fun completeRetirement(id: String, remainingDrafts: List<EditorDraft>, drafts: EditorDraftRepository?, originKey: String?): Set<String> =
        withContext(Dispatchers.IO) {
            LocalDataMaintenance.access {
                DraftAssetContentAccess.withRequest(context.filesDir.canonicalFile.toPath(), id) {
                    val request = storage.loadEntity(retirementType, id, DraftAssetRetirement.serializer(), requireReadable = true)
                        ?: return@withRequest emptySet()
                    check(request.originKey == originKey) { "草稿回收请求不匹配" }
                    completeRetirementRequest(request, remainingDrafts, drafts)
                }
            }
        }

    internal suspend fun resumeRetirements(remainingDrafts: List<EditorDraft>) = resumeRetirements(remainingDrafts, null)

    internal suspend fun resumeRetirements(drafts: EditorDraftRepository) = resumeRetirements(emptyList(), drafts)

    private suspend fun resumeRetirements(remainingDrafts: List<EditorDraft>, drafts: EditorDraftRepository?) = withContext(Dispatchers.IO) {
        LocalDataMaintenance.access {
            val requests = mutableListOf<DraftAssetRetirement>()
            storage.forEachUncached(retirementType, DraftAssetRetirement.serializer(), requireCompleteRead = true) {
                requests.add(it)
            }
            requests.sortBy { it.createdAt }
            for (listed in requests) {
                try {
                    DraftAssetContentAccess.withRequest(context.filesDir.canonicalFile.toPath(), listed.id) {
                        // A concurrent completion/cancel may have consumed this snapshot.
                        // Reacquire only the same durable intent, never a replaced one.
                        val request = storage.loadEntity(retirementType, listed.id, DraftAssetRetirement.serializer(), requireReadable = true)
                            ?: return@withRequest
                        if (request != listed || request.originKey != null) return@withRequest
                        fun active(current: List<EditorDraft>) = current.any {
                            it.id == request.discardedDraftId && draftFingerprint(it) == request.discardedDraftFingerprint
                        }
                        // Retain the pre-existing no-op path without reading live
                        // draft contents. The final guard repeats this after proof.
                        val stillActive = if (drafts == null) active(remainingDrafts)
                            else drafts.withDraftsForAssetCleanup { active(it) }
                        if (stillActive) return@withRequest
                        completeRetirementRequest(request, remainingDrafts, drafts, resuming = true)
                        Unit
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (error: Exception) { android.util.Log.e("EditorDraftAssetService", "草稿资源回收等待重试", error) }
            }
        }
    }

    // An unchanged snapshot only authorizes its listed, direct session files.
    internal suspend fun cleanupRedundantSnapshot(draft: EditorDraft, drafts: EditorDraftRepository) {
        val session = draft.draftSessionId
        if (session.isBlank() || safeName(session) != session || session == "." || session == "..") return
        val directory = draftDir(session)
        val candidates = draft.draftAssetPaths.filterTo(linkedSetOf()) {
            val file = File(it)
            file.isAbsolute && file.parentFile == directory && Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)
        }
        if (candidates.isNotEmpty()) deleteUnreferencedDraftAssets(drafts, files = candidates)
    }

    suspend fun deleteUnreferencedDraftAssets(
        remainingDrafts: List<EditorDraft>, sessions: List<String> = emptyList(), files: Set<String> = emptySet(),
        requireFileDeletion: Boolean = false,
    ): Set<String> = deleteUnreferencedDraftAssets(remainingDrafts, null, sessions, files, requireFileDeletion)

    internal suspend fun deleteUnreferencedDraftAssets(
        drafts: EditorDraftRepository, sessions: List<String> = emptyList(), files: Set<String> = emptySet(),
        requireFileDeletion: Boolean = false,
    ): Set<String> = deleteUnreferencedDraftAssets(emptyList(), drafts, sessions, files, requireFileDeletion)

    private suspend fun deleteUnreferencedDraftAssets(
        remainingDrafts: List<EditorDraft>, drafts: EditorDraftRepository?, sessions: List<String>, files: Set<String>,
        requireFileDeletion: Boolean,
    ): Set<String> = withContext(Dispatchers.IO) {
        LocalDataMaintenance.access {
            val request = prepareRetirementRequest(sessions, files, requireFileDeletion, null, null)
            completeRetirement(request.id, remainingDrafts, drafts, null)
        }
    }

    private suspend fun completeRetirementRequest(
        request: DraftAssetRetirement, remainingDrafts: List<EditorDraft>,
        drafts: EditorDraftRepository? = null, resuming: Boolean = false,
    ): Set<String> {
        check(request.version == 1) { "草稿回收版本不支持" }
        val root = checkedRoot()
        val identity = retirementRootMutex.withLock { retirementRoot(root) }
        // Replacing/restoring the resource root invalidates old device-local deletion authority.
        if (request.epoch != identity.epoch) {
            storage.deleteUncachedIfUnchanged(retirementType, request.id, request, DraftAssetRetirement.serializer())
            return emptySet()
        }
        fun collectProtectedDirectories(currentDrafts: List<EditorDraft>) = buildSet {
            for (draft in currentDrafts) {
                add(sessionDirectory(draft.draftSessionId, root))
                val modalImage = draft.openModalState?.takeIf { draft.entityType == EditorDraftType.CHARACTER_CARD }?.let {
                    modalJson.decodeFromString(CharacterOpenModalState.serializer(), it).character?.appearanceImage
                }
                val references = draft.draftAssetPaths + draft.pendingDeletedAssets +
                    draft.characterPayload?.let(::ownedAssetPaths).orEmpty() + listOfNotNull(modalImage)
                references.forEach { reference ->
                    val resolved = BackupDataRegistry.canonicalLocalMediaPath(context.filesDir, reference)
                    val path = File(resolved ?: reference).canonicalFile.toPath()
                    if (path != root && path.startsWith(root)) add(root.resolve(root.relativize(path).getName(0)))
                }
            }
        }
        fun admitted(value: String): Path = checkNotNull(deletionPath(value, root)) { "草稿资源路径已变化" }.also {
            check(it != root.resolve(identity.marker)) { "草稿回收标记不能删除" }
        }
        val directories = request.directories.associateBy { admitted(it.path) }
        val files = request.files.associateBy { admitted(it.path) }
        return DraftAssetContentAccess.withSessions(contentSessions(root, directories.keys + files.keys)) {
            val proofs = files.keys.associateWith { path ->
                try { Result.success(fileProof(path)) }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (error: Exception) { Result.failure(error) }
            }
            var protectedDirectories = emptySet<Path>()
            var activeDiscardedDraft = false
            val cleared = mutableSetOf<Path>()
            val removed = mutableSetOf<String>()
            var retryNeeded = false
            fun protected(path: Path) = root.resolve(root.relativize(path).getName(0)) in protectedDirectories
            fun emptyDirectory(path: Path): Boolean = try { Files.deleteIfExists(path); true }
                catch (_: DirectoryNotEmptyException) { false }
            fun prune(path: Path) {
                for (parent in parents(path, root)) {
                    if (directories[parent]?.prunable != true || parent !in cleared) break
                    check(parent.toFile().canonicalFile.toPath() == parent) { "草稿资源路径已变化" }
                    if (!emptyDirectory(parent)) break
                }
            }
            val candidates = linkedSetOf<String>().apply {
                directories.keys.sortedBy { it.nameCount }.forEach { add(it.toString()) }
                files.keys.forEach { add(it.toString()) }
            }
            // A pending deletion is an intent, not a live media owner of its own candidates.
            val ownerTypes = BackupDataRegistry.entitySerializers.keys - "pending_deletions"
            // The storage helper returns before its guard for an empty candidate
            // set. Preserve request ownership even on that no-resource path.
            if (candidates.isEmpty() && resuming) {
                fun active(current: List<EditorDraft>) = current.any {
                    it.id == request.discardedDraftId && draftFingerprint(it) == request.discardedDraftFingerprint
                }
                activeDiscardedDraft = if (drafts == null) active(remainingDrafts)
                    else drafts.withDraftsForAssetCleanup { active(it) }
            }
            storage.deleteUnreferencedRegisteredMedia(candidates, ownerTypes, guard = { validateOwners ->
                suspend fun commit(currentDrafts: List<EditorDraft>): Boolean {
                    if (resuming && currentDrafts.any {
                        it.id == request.discardedDraftId && draftFingerprint(it) == request.discardedDraftFingerprint
                    }) {
                        activeDiscardedDraft = true
                        return true // The pending request stays durable; no deletion callback runs.
                    }
                    protectedDirectories = collectProtectedDirectories(currentDrafts)
                    return validateOwners()
                }
                if (drafts == null) commit(remainingDrafts)
                else drafts.withDraftsForAssetCleanup { commit(it) }
            }) { value ->
                val path = admitted(value)
                if (!protected(path) && parents(path, root).all { it in cleared }) {
                    val directory = directories[path]
                    if (directory != null) {
                        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                            val attributes = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                            check(attributes.isDirectory) { "草稿资源目录已变化" }
                            if (directory.fileKey != null && directory.fileKey != attributes.fileKey()?.toString()) return@deleteUnreferencedRegisteredMedia
                        }
                        if (directory.prunable || directory.originals.isNotEmpty()) {
                            val deleted = if (request.requireFileDeletion && directory.originals.isNotEmpty()) {
                                Files.deleteIfExists(path); true
                            } else emptyDirectory(path)
                            if (deleted) removed.addAll(directory.originals)
                            else if (directory.originals.isNotEmpty()) retryNeeded = true
                        }
                        cleared.add(path)
                    } else {
                        val file = files.getValue(path)
                        // A replay never enumerates the old namespace or deletes changed/new bytes.
                        val proof = proofs.getValue(path).getOrThrow()
                        if (proof?.version != file.version || !matchesProof(path, proof)) return@deleteUnreferencedRegisteredMedia
                        val deleted = if (request.requireFileDeletion) { Files.deleteIfExists(path); true }
                            else path.toFile().let { it.delete() || !it.exists() }
                        if (deleted) removed.addAll(file.originals)
                        else retryNeeded = true
                    }
                    prune(path)
                }
            }
            if (!retryNeeded && !activeDiscardedDraft) storage.deleteUncachedIfUnchanged(retirementType, request.id, request, DraftAssetRetirement.serializer())
            removed
        }
    }


    suspend fun deleteFiles(paths: Iterable<String>) = withContext(Dispatchers.IO) {
        com.example.chatbar.domain.backup.LocalDataMaintenance.access {
            paths.distinct().forEach { path ->
                runCatching {
                    val file = File(path)
                    if (isDraftAsset(path)) {
                        val root = checkedRoot()
                        val target = deletionPath(path, root) ?: return@runCatching
                        DraftAssetContentAccess.withSessions(contentSessions(root, listOf(target))) {
                            if (file.exists()) file.delete()
                        }
                    } else if (file.exists()) file.delete()
                }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            }
        }
    }

    fun ownedAssetPaths(card: CharacterCard): List<String> = card.assetPaths()

    // This check can veto automatic cleanup, never authorize deletion of an alias.
    internal fun mayReferenceDraftAssets(card: CharacterCard): Boolean = try {
        val files = context.filesDir
        val root = File(files, "draft_assets").canonicalFile.toPath()
        ownedAssetPaths(card).any { raw ->
            val resolved = BackupDataRegistry.canonicalLocalMediaPath(files, raw)
            File(resolved ?: raw).canonicalFile.toPath().startsWith(root)
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        true // Uncertain references must leave the saved draft available for recovery.
    }

    private suspend fun copyUriToDraft(draftSessionId: String, uri: Uri, fileName: String): String =
        writeDraftFile(draftSessionId, fileName) { file ->
            val input = context.contentResolver.openInputStream(uri) ?: error("无法读取所选文件")
            input.use { inputStream -> file.outputStream().use { output -> inputStream.copyTo(output) } }
            check(file.exists() && file.length() > 0L) { "草稿文件复制失败" }
        }

    // Promotion resolves accepted local spellings. Keep the File(path)-based
    // deletion predicate unchanged until those callers use the resolved path too.
    private fun draftSourceFile(path: String?): File? {
        if (path.isNullOrBlank()) return null
        return runCatching {
            val canonical = BackupDataRegistry.canonicalLocalMediaPath(context.filesDir, path)
                ?: return@runCatching null
            File(canonical).takeIf { it.toPath().startsWith(draftRoot().canonicalFile.toPath()) }
        }.getOrNull()
    }

    private fun materializeFile(path: String?, dirName: String): String? {
        return com.example.chatbar.domain.backup.LocalDataMaintenance.access {
            val source = draftSourceFile(path) ?: return path
            check(source.isFile && source.length() > 0L) {
                "草稿资源文件不存在或为空：${source.name}"
            }
            val targetDir = File(context.filesDir, dirName).also { if (!it.exists()) it.mkdirs() }
            val target = uniqueFile(targetDir, source.name)
            source.copyTo(target, overwrite = true)
            return target.absolutePath
        }
    }

    private fun uniqueDraftFile(draftSessionId: String, fileName: String): File =
        uniqueFile(draftDir(draftSessionId), safeName(fileName))

    private fun uniqueFile(dir: File, fileName: String): File {
        if (!dir.exists()) dir.mkdirs()
        val name = safeName(fileName).ifBlank { "draft.txt" }
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var candidate = File(dir, name)
        var index = 2
        while (candidate.exists()) {
            val suffix = if (ext.isBlank()) "" else ".$ext"
            candidate = File(dir, "${base}_$index$suffix")
            index += 1
        }
        return candidate
    }

    private fun safeName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "draft.txt" }

    private fun draftRoot(): File = File(context.filesDir, "draft_assets").also {
        if (!it.exists()) it.mkdirs()
    }

    private fun draftDir(draftSessionId: String): File = File(draftRoot(), safeName(draftSessionId))
}
