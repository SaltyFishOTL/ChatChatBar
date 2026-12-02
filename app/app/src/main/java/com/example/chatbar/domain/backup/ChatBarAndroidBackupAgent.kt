package com.example.chatbar.domain.backup

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.os.ParcelFileDescriptor
import android.util.AtomicFile
import java.io.DataInputStream
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

class ChatBarAndroidBackupAgent : BackupAgent() {
    override fun onBackup(oldState: ParcelFileDescriptor?, data: BackupDataOutput, newState: ParcelFileDescriptor) = Unit

    override fun onRestore(data: BackupDataInput, appVersionCode: Int, newState: ParcelFileDescriptor) = Unit

    override fun onFullBackup(data: FullBackupDataOutput) {
        val snapshot = File(filesDir, AndroidBackupModelMetadata.SNAPSHOT_NAME)
        try {
            val metadata = AndroidBackupModelMetadata.capture(filesDir)
            snapshot.writeText(Json.encodeToString(metadata))
            super.onFullBackup(data)
        } finally {
            snapshot.delete()
        }
    }

    override fun onRestoreFile(
        data: ParcelFileDescriptor, size: Long, destination: File, type: Int, mode: Long, mtime: Long
    ) {
        val relative = destination.relativeToOrNull(filesDir)?.invariantSeparatorsPath
        if (relative == null || !AndroidBackupModelMetadata.contains(relative)) {
            super.onRestoreFile(data, size, destination, type, mode, mtime)
            return
        }
        // Older Android backups carried the original records under their live paths.
        require(size in 1..Int.MAX_VALUE.toLong()) { "无效的模型配置备份大小" }
        val bytes = ByteArray(size.toInt())
        DataInputStream(ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(data.fileDescriptor)))
            .use { it.readFully(bytes) }
        restoreRecord(relative, Json.parseToJsonElement(bytes.decodeToString()).jsonObject)
    }

    override fun onRestoreFinished() {
        val snapshot = File(filesDir, AndroidBackupModelMetadata.SNAPSHOT_NAME)
        if (!snapshot.isFile) return
        val records = Json.decodeFromString<Map<String, JsonObject>>(snapshot.readText())
        require(records.keys.all(AndroidBackupModelMetadata::contains)) { "无效的模型配置备份路径" }
        records.forEach(::restoreRecord)
        check(snapshot.delete()) { "无法清理已恢复的模型配置备份" }
    }

    private fun restoreRecord(relative: String, record: JsonObject) {
        val file = AtomicFile(BackupDataRegistry.target(filesDir, relative))
        val content = AndroidBackupModelMetadata.redact(relative, record).toString().encodeToByteArray()
        val output = file.startWrite()
        try {
            output.write(content)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }
}
