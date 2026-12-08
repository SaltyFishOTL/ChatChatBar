package com.example.chatbar.data.repository

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.example.chatbar.data.local.JsonFileStorage.FileStamp
import com.example.chatbar.data.local.JsonFileStorage.DirectoryFingerprint
import com.example.chatbar.domain.image.NovelAiGenerationHistoryEntry
import com.example.chatbar.domain.image.NovelAiGenerationHistoryImage
import com.example.chatbar.domain.image.NovelAiHistoryFoldType
import com.example.chatbar.domain.image.NovelAiHistoryFolding
import com.example.chatbar.domain.image.hasMissingHistorySource
import com.example.chatbar.domain.image.recordedImageGuidance
import com.example.chatbar.domain.image.withCompletionCancellation
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

data class NovelAiHistorySummary(
    val id: String,
    val createdAt: Long,
    val images: List<NovelAiGenerationHistoryImage>,
    val hasMissingHistorySource: Boolean
) {
    companion object {
        fun from(entry: NovelAiGenerationHistoryEntry) = NovelAiHistorySummary(
            entry.id, entry.createdAt, entry.images, entry.recipe.recordedImageGuidance.hasMissingHistorySource()
        )
    }
}

internal data class NovelAiHistoryIndexResult(
    val entries: List<NovelAiHistorySummary>,
    val fingerprints: Map<String, NovelAiHistoryFolding.Fingerprint>
)

/** A rebuildable projection. The caller serializes access and owns the file revision. */
internal class NovelAiHistoryIndexStore(private val file: File, private val legacyFile: File? = null) {
    private var opened: SQLiteDatabase? = null
    private var legacyChecked = false
    private val imagesSerializer = ListSerializer(NovelAiGenerationHistoryImage.serializer())
    private val foldSerializer = NovelAiHistoryFolding.Fingerprint.serializer()
    private val foldColumns = listOf("fold_full", "fold_base", "fold_content", "fold_style")
    private val summaryColumns = arrayOf("entry_id", "created_at", "images_json", "missing_source")
    private val json = Json { encodeDefaults = true }

    fun exists(): Boolean = file.isFile

    fun reset() {
        close()
        SQLiteDatabase.deleteDatabase(file)
        legacyFile?.let { SQLiteDatabase.deleteDatabase(it) }
        check(!file.exists() && legacyFile?.exists() != true) { "无法清除旧图片历史索引" }
        legacyChecked = true
    }

    fun close() {
        opened?.close()
        opened = null
    }

    fun migrateLegacy() {
        if (legacyChecked) return
        legacyChecked = true
        val old = legacyFile ?: return
        if (!old.isFile) return
        // The old index used rollback journaling. A leftover journal means it needs rebuilding.
        if (!file.exists() && listOf("-wal", "-journal").none { File(old.path + it).exists() }) {
            try {
                file.parentFile?.mkdirs()
                Files.move(old.toPath(), file.toPath(), ATOMIC_MOVE)
            } catch (error: java.io.IOException) {
                System.err.println("Studio history index migration: ${error.javaClass.simpleName}")
            }
        }
        SQLiteDatabase.deleteDatabase(old)
    }

    suspend fun existingRecent(limit: Int): List<NovelAiHistorySummary>? {
        if (!exists()) return null
        opened?.let { return recent(limit) }
        return SQLiteDatabase.openDatabase(
            file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
        ).use { db ->
            if (db.version !in 1..VERSION) null else query(db, selection = "image_count > 0", limit = limit).entries
        }
    }

    private fun database(): SQLiteDatabase {
        opened?.let { return it }
        file.parentFile?.mkdirs()
        val db = SQLiteDatabase.openDatabase(
            file.path, null, SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS or
                SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING
        )
        try {
            db.rawQuery("PRAGMA journal_mode=WAL", null).use { it.moveToFirst() }
            db.execSQL("PRAGMA synchronous=NORMAL")
            if (db.version != VERSION) {
                db.transaction {
                    if (version != 1) {
                        execSQL("DROP TABLE IF EXISTS history")
                        execSQL("DROP TABLE IF EXISTS metadata")
                        execSQL(
                        """CREATE TABLE history (
                            entry_id TEXT PRIMARY KEY, created_at INTEGER NOT NULL,
                            images_json TEXT NOT NULL, image_count INTEGER NOT NULL, missing_source INTEGER NOT NULL,
                            search_text TEXT NOT NULL, fold_full TEXT NOT NULL, fold_base TEXT NOT NULL,
                            fold_content TEXT NOT NULL, fold_style TEXT NOT NULL,
                            file_size INTEGER NOT NULL, last_modified TEXT NOT NULL, file_key TEXT
                        )""".trimIndent()
                        )
                        execSQL("CREATE INDEX history_newest ON history(created_at DESC, entry_id)")
                    } else {
                        execSQL("ALTER TABLE history ADD COLUMN file_key TEXT")
                    }
                    execSQL(
                        """CREATE TABLE IF NOT EXISTS metadata (
                            id INTEGER PRIMARY KEY, dir_last_modified TEXT NOT NULL,
                            file_count INTEGER NOT NULL, names_hash INTEGER NOT NULL
                        )""".trimIndent()
                    )
                    version = VERSION
                }
            }
        } catch (failure: Throwable) {
            db.close()
            throw failure
        }
        return db.also { opened = it }
    }

    fun fingerprint(): DirectoryFingerprint? =
        database().rawQuery("SELECT dir_last_modified, file_count, names_hash FROM metadata WHERE id=1", null)
            .use { if (it.moveToFirst()) DirectoryFingerprint(it.getString(0), it.getInt(1), it.getLong(2)) else null }

    fun writeFingerprint(fingerprint: DirectoryFingerprint?) {
        if (fingerprint == null) database().delete("metadata", null, null)
        else database().execSQL(
            "INSERT OR REPLACE INTO metadata VALUES (1, ?, ?, ?)",
            arrayOf<Any>(fingerprint.lastModified, fingerprint.fileCount, fingerprint.namesHash)
        )
    }

    suspend fun reconcile(
        files: Map<String, FileStamp>,
        mutex: Mutex = Mutex(),
        onPriorityIndexed: suspend () -> Unit = {},
        read: suspend (String) -> Pair<NovelAiGenerationHistoryEntry, FileStamp>?
    ) {
        val indexed = mutex.withLock {
            writeFingerprint(null)
            database().query(
                "history", arrayOf("entry_id", "file_size", "last_modified", "file_key"), null, null, null, null, null
            ).use { cursor ->
                buildMap<String, IndexedFileStamp> {
                    while (cursor.moveToNext()) {
                        put(cursor.getString(0), IndexedFileStamp(cursor.getLong(1), cursor.getString(2), cursor.getString(3)))
                    }
                }
            }
        }
        val context = currentCoroutineContext()
        val changed = files.entries.filter { (id, stamp) ->
            val fileKey = stamp.key?.toString()
            fileKey == null || indexed[id] != IndexedFileStamp(stamp.size, stamp.modified.toString(), fileKey)
        }
        val priority = if (indexed.isEmpty()) {
            changed.sortedByDescending { it.value.modified }.take(PRIORITY_RECORDS)
        } else emptyList()
        suspend fun indexBatch(batch: List<Map.Entry<String, FileStamp>>) {
            val projected = ArrayList<Pair<String, ContentValues?>>(batch.size)
            var projectedChars = 0
            suspend fun commit() {
                if (projected.isEmpty()) return
                mutex.withLock {
                    database().transaction {
                        projected.forEach { (id, row) ->
                            if (row == null) delete("history", "entry_id = ?", arrayOf(id)) else replaceRow(row)
                        }
                    }
                }
                projected.clear()
                projectedChars = 0
                yield()
            }
            for ((id, _) in batch) {
                context.ensureActive()
                val row = read(id)?.let { (entry, stamp) -> values(id, entry, stamp) }
                val chars = row?.valueSet()?.sumOf { (it.value as? String)?.length ?: 0 } ?: 0
                // Large Prompt rows share a bounded batch even when there are fewer than 256.
                if (projectedChars + chars > MAX_PROJECTED_CHARS) commit()
                projected.add(id to row)
                projectedChars += chars
            }
            commit()
        }
        if (priority.isNotEmpty()) {
            indexBatch(priority)
            onPriorityIndexed()
            yield()
        }
        val priorityIds = priority.mapTo(hashSetOf()) { it.key }
        val remaining = changed.filterNot { it.key in priorityIds }
        for (batch in remaining.chunked(RECONCILE_BATCH_SIZE)) {
            indexBatch(batch)
            yield()
        }
        for (batch in (indexed.keys - files.keys).chunked(RECONCILE_BATCH_SIZE)) {
            context.ensureActive()
            mutex.withLock {
                database().transaction {
                    batch.forEach { delete("history", "entry_id = ?", arrayOf(it)) }
                }
            }
            yield()
        }
    }

    fun upsert(id: String, entry: NovelAiGenerationHistoryEntry, stamp: FileStamp) {
        database().replaceRow(values(id, entry, stamp))
    }

    fun remove(id: String) {
        database().delete("history", "entry_id = ?", arrayOf(id))
    }

    fun clear() {
        database().delete("history", null, null)
    }

    private fun values(id: String, entry: NovelAiGenerationHistoryEntry, stamp: FileStamp): ContentValues {
        val summary = NovelAiHistorySummary.from(entry)
        val searchable = sequenceOf(entry.recipe.stylePrompt, entry.recipe.basePrompt)
            .plus(entry.recipe.characters.asSequence().map { it.prompt })
            .joinToString("\u0000", transform = ::foldSearchCase)
        val fingerprints = NovelAiHistoryFolding.fingerprints(entry)
        return ContentValues().apply {
            put("entry_id", id)
            put("created_at", summary.createdAt)
            put("images_json", json.encodeToString(imagesSerializer, summary.images))
            put("image_count", summary.images.size)
            put("missing_source", summary.hasMissingHistorySource)
            put("search_text", searchable)
            foldColumns.zip(fingerprints).forEach { (column, value) ->
                put(column, json.encodeToString(foldSerializer, value))
            }
            put("file_size", stamp.size)
            put("last_modified", stamp.modified.toString())
            put("file_key", stamp.key?.toString())
        }
    }

    private data class IndexedFileStamp(val size: Long, val modified: String, val fileKey: String?)

    suspend fun recent(limit: Int): List<NovelAiHistorySummary> {
        if (limit <= 0) return emptyList()
        return query(database(), selection = "image_count > 0", limit = limit).entries
    }

    suspend fun query(search: String = "", fold: NovelAiHistoryFoldType? = null): NovelAiHistoryIndexResult {
        val query = search.trim()
        return query(
            database(),
            selection = if (query.isEmpty()) null else "instr(search_text, ?) > 0",
            arguments = if (query.isEmpty()) null else arrayOf(foldSearchCase(query)),
            foldColumn = fold?.ordinal?.let(foldColumns::getOrNull)
        )
    }

    private suspend fun query(
        db: SQLiteDatabase,
        selection: String?,
        arguments: Array<String>? = null,
        foldColumn: String? = null,
        limit: Int? = null
    ): NovelAiHistoryIndexResult = withCompletionCancellation { signal ->
        val context = currentCoroutineContext()
        val columns = if (foldColumn == null) summaryColumns else summaryColumns + foldColumn
        val entries = mutableListOf<NovelAiHistorySummary>()
        val folds = mutableMapOf<String, NovelAiHistoryFolding.Fingerprint>()
        val sql = buildString {
            append("SELECT ").append(columns.joinToString(",")).append(" FROM history")
            if (selection != null) append(" WHERE ").append(selection)
            append(" ORDER BY created_at DESC, entry_id")
            if (limit != null) append(" LIMIT ").append(limit)
        }
        db.rawQuery(sql, arguments, signal).use { cursor ->
            while (cursor.moveToNext()) {
                context.ensureActive()
                val id = cursor.getString(0)
                entries += NovelAiHistorySummary(
                    id, cursor.getLong(1), json.decodeFromString(imagesSerializer, cursor.getString(2)),
                    cursor.getInt(3) != 0
                )
                if (foldColumn != null) folds[id] = json.decodeFromString(foldSerializer, cursor.getString(4))
            }
        }
        NovelAiHistoryIndexResult(entries, folds)
    }

    private fun SQLiteDatabase.replaceRow(values: ContentValues) {
        insertWithOnConflict("history", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            .also { check(it != -1L) { "历史索引写入失败" } }
    }

    private inline fun SQLiteDatabase.transaction(block: SQLiteDatabase.() -> Unit) {
        beginTransactionNonExclusive()
        try {
            block()
            setTransactionSuccessful()
        } finally {
            endTransaction()
        }
    }

    private fun foldSearchCase(text: String): String = buildString(text.length) {
        text.forEach { append(it.uppercaseChar().lowercaseChar()) }
    }

    companion object {
        private const val VERSION = 2
        private const val PRIORITY_RECORDS = 20
        private const val RECONCILE_BATCH_SIZE = 256
        private const val MAX_PROJECTED_CHARS = 2 * 1024 * 1024
    }
}
