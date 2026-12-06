package com.example.chatbar.domain.backup

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.os.ParcelFileDescriptor
import java.io.DataInputStream
import java.io.File
import kotlinx.serialization.json.Json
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
        val relative = AndroidBackupModelMetadata.legacyPath(filesDir, destination)
        if (relative == null) {
            super.onRestoreFile(data, size, destination, type, mode, mtime)
            return
        }
        // Older Android backups carried the original records under their live paths.
        require(size in 1..Int.MAX_VALUE.toLong()) { "无效的模型配置备份大小" }
        val bytes = ByteArray(size.toInt())
        DataInputStream(ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(data.fileDescriptor)))
            .use { it.readFully(bytes) }
        AndroidBackupModelMetadata.restoreRecord(
            filesDir, relative, Json.parseToJsonElement(bytes.decodeToString()).jsonObject, AppBackupBootstrap::syncDirectory
        )
    }

    override fun onRestoreFinished() {
        AndroidBackupModelMetadata.restoreSnapshot(filesDir, AppBackupBootstrap::syncDirectory)
    }
}
