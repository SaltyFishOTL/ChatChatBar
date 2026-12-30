package com.example.chatbar.domain.draft

import android.content.Context
import android.net.Uri
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.domain.card.assetPaths
import com.example.chatbar.data.local.entity.DocumentInfo
import com.example.chatbar.data.local.entity.EditorDraft
import com.example.chatbar.data.local.entity.EditorDraftType
import com.example.chatbar.domain.backup.LocalDataMaintenance
import com.example.chatbar.domain.backup.BackupDataRegistry
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

class EditorDraftAssetService(private val context: Context) {
    private val modalJson = Json { ignoreUnknownKeys = true }

    fun isDraftAsset(path: String?): Boolean =
        !path.isNullOrBlank() && runCatching {
            File(path).canonicalFile.toPath().startsWith(draftRoot().canonicalFile.toPath())
        }.getOrDefault(false)

    suspend fun copyImageToDraft(draftSessionId: String, uri: Uri, extension: String): String =
        copyUriToDraft(draftSessionId, uri, "img_${UUID.randomUUID()}.$extension")

    suspend fun writeDocumentToDraft(draftSessionId: String, fileName: String, content: String): String =
        withContext(Dispatchers.IO) {
        com.example.chatbar.domain.backup.LocalDataMaintenance.access {
            val file = uniqueDraftFile(draftSessionId, fileName)
            file.writeText(content)
            file.absolutePath
        }
    }

    suspend fun copyDocumentToDraft(draftSessionId: String, uri: Uri, fileName: String): String =
        copyUriToDraft(draftSessionId, uri, fileName)

    fun newDraftFile(draftSessionId: String, fileName: String): File =
        uniqueDraftFile(draftSessionId, fileName)

    suspend fun stageExistingFile(draftSessionId: String, path: String, fallbackName: String): String =
        withContext(Dispatchers.IO) {
        com.example.chatbar.domain.backup.LocalDataMaintenance.access {
            val source = File(path)
            val file = uniqueDraftFile(draftSessionId, source.name.takeIf { it.isNotBlank() } ?: fallbackName)
            if (source.exists()) source.copyTo(file, overwrite = true) else file.writeText("")
            file.absolutePath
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
            draftDir(draftSessionId).deleteRecursively()
        }
    }

    private fun protectedDirectories(remainingDrafts: List<EditorDraft>, root: Path): Set<Path> = buildSet {
        fun sessionDirectory(session: String): Path = draftDir(session).canonicalFile.toPath().also {
            check(it.parent == root) { "草稿资源目录无效" }
        }
        fun namespace(path: Path): Path? = path.takeIf { it != root && it.startsWith(root) }
            ?.let { root.resolve(root.relativize(it).getName(0)) }
        for (draft in remainingDrafts) {
            add(sessionDirectory(draft.draftSessionId))
            val modalImage = draft.openModalState?.takeIf { draft.entityType == EditorDraftType.CHARACTER_CARD }?.let {
                modalJson.decodeFromString(CharacterOpenModalState.serializer(), it).character?.appearanceImage
            }
            val references = draft.draftAssetPaths + draft.pendingDeletedAssets +
                draft.characterPayload?.let(::ownedAssetPaths).orEmpty() + listOfNotNull(modalImage)
            references.mapNotNullTo(this) { reference ->
                val canonical = BackupDataRegistry.canonicalLocalMediaPath(context.filesDir, reference)
                namespace(File(canonical ?: reference).canonicalFile.toPath())
            }
        }
    }

    // Called under withDraftsForAssetCleanup. Opening an editor must not recursively
    // remove a session: another formal card may own one of its files without a draft.
    internal suspend fun cleanupRedundantSnapshot(
        draft: EditorDraft, remaining: List<EditorDraft>, storage: JsonFileStorage,
    ) = withContext(Dispatchers.IO) {
        if (draft.draftAssetPaths.isEmpty()) return@withContext
        val files = context.filesDir
        val root = files.canonicalFile.toPath().resolve("draft_assets")
        val session = draft.draftSessionId
        if (session.isBlank() || safeName(session) != session || session == "." || session == "..") return@withContext
        val directory = root.resolve(session)
        if (directory.toFile().canonicalFile.toPath() != directory ||
            directory in protectedDirectories(remaining, root)) return@withContext
        val candidates = draft.draftAssetPaths.mapNotNullTo(linkedSetOf()) { raw ->
            val file = File(raw)
            if (!file.isAbsolute || file.parentFile != File(File(files, "draft_assets"), session)) return@mapNotNullTo null
            val path = directory.resolve(file.name)
            path.toString().takeIf { file.canonicalFile.toPath() == path &&
                Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS) }
        }
        storage.deleteUnreferencedRegisteredMedia(candidates, BackupDataRegistry.entitySerializers.keys) { raw ->
            val path = File(raw).toPath()
            if (path.parent == directory && path.toFile().canonicalFile.toPath() == path &&
                Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                Files.deleteIfExists(path)
            }
        }
    }

    suspend fun deleteUnreferencedDraftAssets(
        remainingDrafts: List<EditorDraft>,
        sessions: List<String> = emptyList(),
        files: Set<String> = emptySet(),
        requireFileDeletion: Boolean = false,
    ): Set<String> = withContext(Dispatchers.IO) {
        LocalDataMaintenance.access {
            val root = draftRoot().canonicalFile.toPath()
            fun sessionDirectory(session: String): Path = draftDir(session).canonicalFile.toPath().also {
                check(it.parent == root) { "草稿资源目录无效" }
            }
            fun namespace(path: Path): Path? = path.takeIf { it != root && it.startsWith(root) }
                ?.let { root.resolve(root.relativize(it).getName(0)) }
            val protectedDirectories = protectedDirectories(remainingDrafts, root)
            val removed = files.filterTo(mutableSetOf()) { file ->
                val original = File(file)
                if (!original.isAbsolute) return@filterTo false
                val path = original.canonicalFile.toPath()
                val directory = namespace(path) ?: return@filterTo false
                if (directory in protectedDirectories) return@filterTo false
                if (requireFileDeletion) {
                    Files.deleteIfExists(path)
                    true
                } else {
                    path.toFile().let { it.delete() || !it.exists() }
                }
            }
            for (directory in sessions.distinct().map(::sessionDirectory)) {
                if (directory !in protectedDirectories) {
                    check(directory.toFile().deleteRecursively()) { "删除草稿资源目录失败" }
                }
            }
            removed
        }
    }

    suspend fun deleteFiles(paths: Iterable<String>) = withContext(Dispatchers.IO) {
        com.example.chatbar.domain.backup.LocalDataMaintenance.access {
            paths.distinct().forEach { path ->
                runCatching {
                    val file = File(path)
                    if (file.exists()) file.delete()
                }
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
        withContext(Dispatchers.IO) {
        com.example.chatbar.domain.backup.LocalDataMaintenance.access {
            val file = uniqueDraftFile(draftSessionId, fileName)
            val input = context.contentResolver.openInputStream(uri) ?: error("无法读取所选文件")
            input.use { inputStream ->
                file.outputStream().use { output -> inputStream.copyTo(output) }
            }
            check(file.exists() && file.length() > 0L) { "草稿文件复制失败" }
            file.absolutePath
        }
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
