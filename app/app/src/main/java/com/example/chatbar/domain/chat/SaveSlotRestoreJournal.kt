package com.example.chatbar.domain.chat

import android.content.Context
import com.example.chatbar.domain.backup.AppBackupBootstrap
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Records only touched files. An active journal always means to restore the old session. */
internal class SaveSlotRestoreJournal(
    private val files: File,
    private val root: File,
    private val syncDirectory: (File) -> Unit
) {
    private val active = File(root, "active")
    private val originals = File(active, "originals")
    private val newFiles = File(active, "new")
    private val stagingDirectories = File(active, "staging")

    fun begin() {
        mkdir(root)
        check(active.mkdir()) { "已有未完成的读档恢复，请关闭并重新打开应用" }
        syncDirectory(root)
    }

    fun captureEntity(file: File) {
        val relative = file.canonicalFile.relativeTo(files.canonicalFile)
        // Staging files for streaming replacements have two extra path levels.
        if (relative.toPath().nameCount == 3 && relative.startsWith("entities")) capture(file)
    }

    fun capture(file: File) {
        val relative = file.canonicalFile.relativeTo(files.canonicalFile)
        val backup = target(originals, relative.path)
        val marker = target(newFiles, relative.path)
        if (backup.isFile || marker.isFile) return
        if (Files.notExists(file.toPath(), NOFOLLOW_LINKS)) writeAtomically(marker) { }
        else {
            check(file.isFile) { "读档无法备份本地文件" }
            writeAtomically(backup) { output -> file.inputStream().use { it.copyTo(output) } }
        }
    }

    fun recordStaging(directory: File) {
        val relative = directory.canonicalFile.relativeTo(files.canonicalFile)
        require(relative.toPath().nameCount == 3 && relative.startsWith("entities") &&
            (directory.name.startsWith(".replace-") || directory.name.startsWith(".backup-")))
        writeAtomically(target(stagingDirectories, relative.path)) { }
    }

    fun commit() {
        val directories = mutableSetOf<File>()
        visitRecords(newFiles) { file, _ -> collectFileSync(file, directories) }
        visitRecords(originals) { file, _ -> collectFileSync(file, directories) }
        directories.sortedByDescending { it.path.length }.forEach(syncDirectory)
        settle()
    }

    private fun collectFileSync(file: File, directories: MutableSet<File>) {
        if (!Files.notExists(file.toPath(), NOFOLLOW_LINKS)) RandomAccessFile(file, "rw").use { it.fd.sync() }
        var parent = file.parentFile
        while (parent != null && directories.add(parent) && parent != files.canonicalFile) {
            parent = parent.parentFile
        }
    }

    fun recover(): Set<String> {
        val entityTypes = mutableSetOf<String>()
        if (active.exists()) {
            visitRecords(stagingDirectories) { directory, _ ->
                check(directory.deleteRecursively()) { "无法清理未完成的读档暂存目录" }
            }
            fun rememberType(file: File) {
                val relative = file.relativeTo(files.canonicalFile).toPath()
                if (relative.nameCount == 3 && relative.getName(0).toString() == "entities") {
                    entityTypes += relative.getName(1).toString()
                }
            }
            visitRecords(newFiles) { file, _ ->
                rememberType(file)
                Files.deleteIfExists(file.toPath())
                file.parentFile?.takeIf(File::isDirectory)?.let(syncDirectory)
            }
            visitRecords(originals) { file, original ->
                rememberType(file)
                val parent = requireNotNull(file.parentFile)
                mkdir(parent)
                Files.move(original.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                syncDirectory(parent)
                syncDirectory(original.parentFile!!)
            }
            settle()
        }
        root.listFiles { file -> file.name.startsWith("settled-") }?.forEach(File::deleteRecursively)
        return entityTypes
    }

    private fun visitRecords(directory: File, action: (file: File, record: File) -> Unit) {
        if (Files.notExists(directory.toPath())) return
        Files.walk(directory.toPath()).use { paths ->
            paths.filter { path -> Files.isRegularFile(path) && !path.fileName.toString().endsWith(".restore") }
                .forEach { path ->
                    val file = target(files, directory.toPath().relativize(path).toString())
                    action(file, path.toFile())
                }
        }
    }

    private fun settle() {
        val settled = File(root, "settled-${java.util.UUID.randomUUID()}")
        Files.move(active.toPath(), settled.toPath(), ATOMIC_MOVE)
        syncDirectory(root)
        settled.deleteRecursively()
    }

    private fun target(root: File, relative: String): File {
        val file = File(root, relative).canonicalFile
        require(file.toPath().startsWith(root.canonicalFile.toPath()) && file != root.canonicalFile)
        return file
    }

    private fun mkdir(directory: File) {
        if (directory.isDirectory) return
        val parent = requireNotNull(directory.parentFile)
        mkdir(parent)
        check(directory.mkdir() || directory.isDirectory) { "无法准备读档恢复目录" }
        syncDirectory(parent)
    }

    private fun writeAtomically(file: File, write: (FileOutputStream) -> Unit) {
        val parent = requireNotNull(file.parentFile)
        mkdir(parent)
        val temporary = File(parent, ".${file.name}.${java.util.UUID.randomUUID()}.restore")
        try {
            FileOutputStream(temporary).use { output ->
                write(output)
                output.fd.sync()
            }
            Files.move(temporary.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            syncDirectory(parent)
        } finally {
            temporary.delete()
        }
    }

    companion object {
        private val current = ThreadLocal<SaveSlotRestoreJournal>()
        fun captureEntityChange(file: File) { current.get()?.captureEntity(file) }
        fun captureNewMedia(file: File) { current.get()?.capture(file) }
        fun recordEntityStaging(directory: File) { current.get()?.recordStaging(directory) }
        val recording: Boolean get() = current.get() != null

        private fun forApp(context: Context) = SaveSlotRestoreJournal(
            context.filesDir, File(context.noBackupFilesDir, "save-slot-restore"), AppBackupBootstrap::syncDirectory
        )

        suspend fun recoverOnStartup(context: Context) {
            withContext(Dispatchers.IO) { forApp(context).recover() }
        }

        suspend fun <T> run(
            context: Context,
            refreshAfterRecovery: suspend (Set<String>) -> Unit,
            restore: suspend () -> T
        ): T {
            val journal = forApp(context)
            return try {
                withContext(current.asContextElement(journal)) {
                    withContext(Dispatchers.IO) { journal.begin() }
                    val result = restore()
                    currentCoroutineContext().ensureActive()
                    withContext(NonCancellable + Dispatchers.IO) { journal.commit() }
                    result
                }
            } catch (error: Throwable) {
                try {
                    withContext(NonCancellable) {
                        val entityTypes = withContext(Dispatchers.IO) { journal.recover() }
                        if (entityTypes.isNotEmpty()) refreshAfterRecovery(entityTypes)
                    }
                } catch (recovery: Exception) {
                    throw SaveSlotRecoveryRequired(error, recovery)
                }
                throw error
            }
        }
    }
}

internal class SaveSlotRecoveryRequired(restore: Throwable, recovery: Throwable) :
    java.io.IOException("读档恢复尚未完成，请关闭并重新打开应用", recovery) {
    init { addSuppressed(restore) }
}
