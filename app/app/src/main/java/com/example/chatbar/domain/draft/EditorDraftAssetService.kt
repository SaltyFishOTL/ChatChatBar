package com.example.chatbar.domain.draft

import android.content.Context
import android.net.Uri
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.domain.backup.BackupDataRegistry
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.domain.card.assetPaths
import com.example.chatbar.data.local.entity.DocumentInfo
import com.example.chatbar.data.local.entity.EditorDraft
import com.example.chatbar.data.local.entity.EditorDraftType
import com.example.chatbar.domain.backup.LocalDataMaintenance
import java.io.File
import java.nio.file.Files
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.LinkOption
import java.nio.file.SimpleFileVisitor
import java.nio.file.FileVisitResult
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.Path
import java.util.UUID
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
                paths.getOrPut(it) { materializeFile(it, "images") }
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

    suspend fun deleteUnreferencedDraftAssets(
        remainingDrafts: List<EditorDraft>,
        sessions: List<String> = emptyList(),
        files: Set<String> = emptySet(),
        requireFileDeletion: Boolean = false,
    ): Set<String> = withContext(Dispatchers.IO) {
        LocalDataMaintenance.access {
            val visibleRoot = draftRoot().absoluteFile.toPath().normalize()
            // Trust the platform filesDir identity, not a redirected draft_assets root.
            val root = context.filesDir.canonicalFile.toPath().resolve("draft_assets")
            check(draftRoot().canonicalFile.toPath() == root && Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
                "草稿资源根目录无效"
            }
            fun sessionDirectory(session: String): Path = root.resolve(safeName(session)).also {
                check(it.parent == root && it.toFile().canonicalFile.toPath() == it) { "草稿资源目录无效" }
            }
            fun deletionPath(value: String): Path? {
                val original = File(value)
                val visible = original.absoluteFile.toPath().normalize()
                // The platform may alias filesDir itself. That does not authorize
                // redirects within draft_assets or from one session into another.
                val expected = when {
                    visible.startsWith(root) -> visible
                    visible.startsWith(visibleRoot) -> root.resolve(visibleRoot.relativize(visible))
                    else -> return null
                }
                return expected.takeIf {
                    original.canonicalFile.toPath() == it && it.toFile().canonicalFile.toPath() == it
                }
            }
            fun namespace(path: Path): Path? = path.takeIf { it != root && it.startsWith(root) }
                ?.let { root.resolve(root.relativize(it).getName(0)) }
            val protectedDirectories = buildSet {
                for (draft in remainingDrafts) {
                    add(sessionDirectory(draft.draftSessionId))
                    val modalImage = draft.openModalState?.takeIf { draft.entityType == EditorDraftType.CHARACTER_CARD }?.let {
                        modalJson.decodeFromString(CharacterOpenModalState.serializer(), it).character?.appearanceImage
                    }
                    val references = draft.draftAssetPaths + draft.pendingDeletedAssets +
                        draft.characterPayload?.let(::ownedAssetPaths).orEmpty() + listOfNotNull(modalImage)
                    references.mapNotNullTo(this) { namespace(File(it).canonicalFile.toPath()) }
                }
            }
            val explicit = files.mapNotNull { file -> deletionPath(file)?.let { it to file } }
                .groupBy({ it.first }, { it.second })
                .filterKeys { path -> namespace(path)?.let { it !in protectedDirectories } == true }
            val directories = linkedSetOf<Path>()
            val prunable = linkedSetOf<Path>()
            val fileCandidates = linkedSetOf<Path>()
            fun parents(path: Path): List<Path> = generateSequence(path.parent) { it.parent }
                .takeWhile { it != root && it.startsWith(root) }.toList()
            fun includeFile(path: Path) {
                fileCandidates.add(path)
                directories.addAll(parents(path))
            }
            for (path in explicit.keys) {
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                    directories.add(path)
                    directories.addAll(parents(path))
                } else includeFile(path)
            }
            for (directory in sessions.distinct().map(::sessionDirectory)) {
                if (directory in protectedDirectories || Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) continue
                // Collect only this requested namespace. Never follow links into another directory.
                Files.walkFileTree(directory, object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                        check(dir.toFile().canonicalFile.toPath() == dir) { "草稿资源目录已变化" }
                        directories.add(dir)
                        prunable.add(dir)
                        return FileVisitResult.CONTINUE
                    }
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (!attrs.isSymbolicLink) includeFile(file)
                        return FileVisitResult.CONTINUE
                    }
                })
            }
            val removed = mutableSetOf<String>()
            val clearedDirectories = mutableSetOf<Path>()
            fun checkPath(path: Path) {
                check(path.toFile().canonicalFile.toPath() == path) { "草稿资源路径已变化" }
            }
            fun deleteEmptyDirectory(path: Path) {
                checkPath(path)
                try {
                    Files.deleteIfExists(path)
                } catch (_: DirectoryNotEmptyException) {
                    // A retained or newly created file still owns this directory.
                }
            }
            fun pruneParents(path: Path) {
                for (parent in parents(path)) {
                    if (parent !in prunable || parent !in clearedDirectories) break
                    deleteEmptyDirectory(parent)
                }
            }
            // Directory sentinels precede their descendants. A declared directory reference
            // therefore protects its whole subtree, while an owned file keeps its parents nonempty.
            val candidates = linkedSetOf<String>().apply {
                directories.sortedBy { it.nameCount }.forEach { add(it.toString()) }
                fileCandidates.forEach { add(it.toString()) }
            }
            storage.deleteUnreferencedRegisteredMedia(candidates, BackupDataRegistry.entitySerializers.keys) { value ->
                val path = File(value).toPath()
                if (parents(path).all { it in clearedDirectories }) {
                    checkPath(path)
                    if (path in directories) {
                        if (path in explicit) {
                            val deleted = if (requireFileDeletion) { Files.deleteIfExists(path); true }
                                else path.toFile().let { it.delete() || !it.exists() }
                            if (deleted) removed.addAll(explicit.getValue(path))
                        } else if (path in prunable) deleteEmptyDirectory(path)
                        clearedDirectories.add(path)
                    } else {
                        val deleted = if (requireFileDeletion) { Files.deleteIfExists(path); true }
                            else path.toFile().let { it.delete() || !it.exists() }
                        if (deleted) explicit[path]?.let(removed::addAll)
                    }
                    pruneParents(path)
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

    private fun materializeFile(path: String?, dirName: String): String? {
        return com.example.chatbar.domain.backup.LocalDataMaintenance.access {
            if (!isDraftAsset(path)) return path
            val source = File(path!!)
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
