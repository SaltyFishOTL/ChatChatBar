package com.example.chatbar.domain.backup

import android.app.Application
import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.data.repository.ChatRepository
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Synthetic real archive -> merger -> validator -> seal -> transaction -> cold reader. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
class BackupDeclaredIdentityEntryHostTest {
    @get:Rule val temporary = TemporaryFolder(File(System.getProperty("java.io.tmpdir")).canonicalFile)

    @Test fun unknownSessionIdCannotDeleteAnUnselectedFormat() = unselectedFormat(true)
    @Test fun normalUnselectedFormatIsRetained() = unselectedFormat(false)
    @Test fun unknownDraftIdCannotHideUpdatedDraftFromColdReader() = draft(AppBackupRestoreMode.UPDATE_EXISTING, true)
    @Test fun unknownDraftIdCannotHideCopiedDraftFromColdReader() = draft(AppBackupRestoreMode.ADD_COPIES, true)
    @Test fun normalDraftRemainsReadableInBothModes() {
        draft(AppBackupRestoreMode.UPDATE_EXISTING, false)
        draft(AppBackupRestoreMode.ADD_COPIES, false)
    }
    @Test fun unknownDisplayTitleCannotSelectAnUnrelatedFormatForReplacement() = runBlocking {
        val local = temporary.newFolder()
        val source = temporary.newFolder()
        val retained = format(local, "local-format", "Local", "retain verbatim")
        val bytes = retained.readBytes()
        format(source, "incoming-format", "Incoming", "incoming", mapOf("displayTitleOverride" to JsonPrimitive("Local")))
        restore(local, source, AppBackupSelection(globalOptions = setOf("resources")), AppBackupRestoreMode.UPDATE_EXISTING)
        assertTrue("unrelated format must still exist", retained.isFile)
        assertArrayEquals("unrelated format bytes", bytes, retained.readBytes())
        val imported = File(local, "entities/format_cards/incoming-format.json")
        assertTrue("incoming format must retain its own identity", imported.isFile)
        assertEquals(JsonPrimitive("Local"), backupJson.parseToJsonElement(imported.readText()).jsonObject["displayTitleOverride"])
    }

    private fun unselectedFormat(unknown: Boolean) = runBlocking {
        val local = temporary.newFolder()
        val source = temporary.newFolder()
        card(local); session(local); card(source); session(source)
        val retained = format(local, "retained-format", "Keep", "authored content",
            if (unknown) mapOf("sessionId" to JsonPrimitive("session")) else emptyMap())
        val bytes = retained.readBytes()
        restore(local, source, selectedSession(), AppBackupRestoreMode.UPDATE_EXISTING)
        assertTrue("unselected format must survive session replacement", retained.isFile)
        assertArrayEquals(bytes, retained.readBytes())
    }

    private fun draft(mode: AppBackupRestoreMode, unknown: Boolean) = runBlocking {
        val local = temporary.newFolder()
        val source = temporary.newFolder()
        card(source); session(source)
        val content = "  synthetic draft\nkeep whitespace  "
        val value = backupJson.encodeToJsonElement(ChatDraft("session", content, updatedAt = 1)).jsonObject
        write(source, "entities/chat_drafts/session.json", JsonObject(value +
            if (unknown) mapOf("id" to JsonPrimitive("future-label")) else emptyMap()).toString())
        restore(local, source, selectedSession(), mode)
        val restored = File(local, "entities/chat_sessions").listFiles()!!.single { it.extension == "json" }
        val id = backupJson.decodeFromString<ChatSession>(restored.readText()).id
        val reader = ChatRepository(JsonFileStorage(context(local)))
        assertEquals("restored draft must be found by the restored session", content, reader.getSessionDraft(id))
        val raw = File(local, "entities/chat_drafts").listFiles()!!.single { it.extension == "json" }
        if (unknown) assertEquals(JsonPrimitive("future-label"), backupJson.parseToJsonElement(raw.readText()).jsonObject["id"])
        assertEquals(id + ".json", raw.name)
    }

    private suspend fun restore(local: File, source: File, selection: AppBackupSelection, mode: AppBackupRestoreMode) {
        val before = snapshot(source)
        val archive = BackupArchive({}, { _, _, _ -> }, { File(it).inputStream() })
        val packed = temporary.newFile()
        packed.outputStream().use { archive.create(source, temporary.newFolder(), it, null, 10, "synthetic",
            BackupPreferences(), BackupExportCatalog.read(source) {}.plan(selection)) }
        val packedBytes = packed.readBytes()
        val incoming = temporary.newFolder()
        val summary = packed.inputStream().use { archive.extract(it, null, incoming, local, 10) }
        val incomingBefore = snapshot(incoming)
        val workspace = temporary.newFolder()
        val prepared = File(workspace, "prepared")
        BackupMergeEngine(local, incoming, prepared, summary, mode, {}).build()
        BackupEntityValidator.validateTree(context(local), File(prepared, "files"), checkActive = {})
        BackupPreparedSeal.write(prepared, {})
        BackupPreparedSeal.validate(prepared)
        assertEquals("source files unchanged", before, snapshot(source))
        assertEquals("extracted inputs unchanged", incomingBefore, snapshot(incoming))
        assertArrayEquals("input archive unchanged", packedBytes, packed.readBytes())
        val transaction = BackupRestoreTransaction(local, temporary.newFolder(), workspace)
        transaction.schedule()
        assertTrue(transaction.bootstrap({}, { BackupPreparedSeal.validate(it) }))
        transaction.commit()
    }

    private fun selectedSession() = AppBackupSelection(characterIds = setOf("card"), sessions = mapOf("session" to BackupSessionChoice()))
    private fun context(root: File) = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun getFilesDir(): File = root
    }
    private fun snapshot(root: File) = root.walkTopDown().filter(File::isFile).associate {
        it.relativeTo(root).invariantSeparatorsPath to it.readBytes().toList()
    }
    private fun write(root: File, path: String, text: String) = File(root, path).also { it.parentFile!!.mkdirs(); it.writeText(text) }
    private fun card(root: File) = write(root, "entities/character_cards/card.json", backupJson.encodeToString(
        CharacterCard(id = "card", name = "Synthetic", characters = listOf(CharacterInfo("person", "Person")), createdAt = 1, updatedAt = 2)))
    private fun session(root: File) = write(root, "entities/chat_sessions/session.json", backupJson.encodeToString(
        ChatSession(id = "session", characterCardId = "card", title = "Synthetic", createdAt = 1, updatedAt = 2)))
    private fun format(root: File, id: String, name: String, content: String, extra: Map<String, JsonElement> = emptyMap()): File {
        val original = backupJson.encodeToJsonElement(FormatCard(id = id, name = name, content = content, createdAt = 1)).jsonObject
        return write(root, "entities/format_cards/$id.json", JsonObject(original + extra).toString())
    }
}
