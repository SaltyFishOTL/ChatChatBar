package com.example.chatbar.domain.backup

import android.app.Application
import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.data.repository.ChatRepository
import com.example.chatbar.domain.memory.MemoryHashes
import com.example.chatbar.domain.chat.SaveSlotPackageStorage
import com.example.chatbar.domain.rag.ChatMemoryIndexPolicy
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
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
    private val known = Json(backupJson) { ignoreUnknownKeys = true }

    @Test fun unknownSessionIdCannotDeleteAnUnselectedFormat() = unselectedFormat(true)
    @Test fun normalUnselectedFormatIsRetained() = unselectedFormat(false)
    @Test fun unknownDraftIdCannotHideUpdatedDraftFromColdReader() = draft(AppBackupRestoreMode.UPDATE_EXISTING, true)
    @Test fun unknownDraftIdCannotHideCopiedDraftFromColdReader() = draft(AppBackupRestoreMode.ADD_COPIES, true)
    @Test fun normalDraftRemainsReadableInBothModes() {
        draft(AppBackupRestoreMode.UPDATE_EXISTING, false)
        draft(AppBackupRestoreMode.ADD_COPIES, false)
    }
    @Test fun unknownNestedReferenceStringsAndMapKeysRemainAuthored() = runBlocking {
        val source = temporary.newFolder(); val local = temporary.newFolder()
        card(source)
        val authored = buildJsonObject {
            put("sessionId", "session"); put("characterCardId", "card"); put("characterId", "person")
            put("timedWorldInfo", buildJsonObject { put("entry", buildJsonObject { put("entryId", "entry") }) })
        }
        val book = WorldBook("book", "Book", entries = listOf(WorldBookEntry("entry", "Entry")))
        write(source, "entities/world_books/book.json", backupJson.encodeToString(book))
        val original = ChatSession("session", "card", "Synthetic", extraWorldBookIds = listOf("book"),
            timedWorldInfo = mapOf("entry" to TimedEffectState("entry", stickyUntil = 3)), createdAt = 1, updatedAt = 2)
        write(source, "entities/chat_sessions/session.json", JsonObject(backupJson.encodeToJsonElement(original).jsonObject +
            ("future" to authored)).toString())
        restore(local, source, selectedSession(), AppBackupRestoreMode.ADD_COPIES)
        val raw = backupJson.parseToJsonElement(File(local, "entities/chat_sessions").listFiles()!!.single().readText()).jsonObject
        assertEquals("unknown names and map keys are authored data", authored, raw["future"])
        val copied = known.decodeFromJsonElement<ChatSession>(raw)
        val copiedBook = backupJson.decodeFromString<WorldBook>(File(local, "entities/world_books").listFiles()!!.single().readText())
        val entry = copiedBook.entries.single().id
        assertNotEquals("session", copied.id); assertNotEquals("card", copied.characterCardId); assertNotEquals("entry", entry)
        assertEquals(setOf(entry), copied.timedWorldInfo.keys)
        assertEquals(entry, copied.timedWorldInfo.getValue(entry).entryId)
    }
    @Test fun unknownWorldBookCharactersCannotRebindRealCardPeople() = runBlocking {
        val source = temporary.newFolder(); val local = temporary.newFolder()
        fun personCard(root: File, id: String, people: List<CharacterInfo>) = write(root, "entities/character_cards/$id.json",
            backupJson.encodeToString(CharacterCard(id, id, characters = people, createdAt = 1, updatedAt = 2)))
        personCard(local, "retained", listOf(CharacterInfo("local-person", "Actor")))
        val retained = File(local, "entities/character_cards/retained.json").readBytes()
        personCard(local, "updated", emptyList())
        personCard(source, "updated", listOf(CharacterInfo("new-person", "Actor")))
        fun book(root: File, person: String) {
            val value = backupJson.encodeToJsonElement(WorldBook("book", "Book")).jsonObject
            val people = JsonArray(listOf(buildJsonObject { put("id", person); put("name", "Actor") }))
            write(root, "entities/world_books/book.json", JsonObject(value + ("characters" to people)).toString())
        }
        book(local, "local-person"); book(source, "new-person")
        restore(local, source, AppBackupSelection(characterIds = setOf("updated"), globalOptions = setOf("resources")), AppBackupRestoreMode.UPDATE_EXISTING)
        assertArrayEquals(retained, File(local, "entities/character_cards/retained.json").readBytes())
        val updated = backupJson.decodeFromString<CharacterCard>(File(local, "entities/character_cards/updated.json").readText())
        assertEquals("an unknown book field must not overwrite the person's mapping", "new-person", updated.characters.single().id)
        val rawBook = backupJson.parseToJsonElement(File(local, "entities/world_books/book.json").readText()).jsonObject
        assertEquals(JsonPrimitive("new-person"), rawBook["characters"]!!.jsonArray.single().jsonObject["id"])
    }
    @Test fun dottedUnknownPlayerPathCannotSuppressTheDeclaredBinding() = runBlocking {
        val source = temporary.newFolder(); val local = temporary.newFolder(); card(source)
        val reference = PlayerCharacterReference("card", "person")
        val player = PlayerSetting(updatedAt = 1, playerAvatar = PlayerAvatar(PlayerAvatarSource.CHARACTER, character = reference))
        val unknown = buildJsonObject { put("characterCardId", "not-imported"); put("characterId", "unrelated") }
        val fields = linkedMapOf<String, JsonElement>("playerAvatar.character" to unknown)
        fields.putAll(backupJson.encodeToJsonElement(player).jsonObject)
        write(source, "entities/player_setting.json", JsonObject(fields).toString())
        restore(local, source, AppBackupSelection(characterIds = setOf("card"), globalOptions = setOf("player")), AppBackupRestoreMode.ADD_COPIES)
        val raw = backupJson.parseToJsonElement(File(local, "entities/player_setting.json").readText()).jsonObject
        assertEquals(unknown, raw["playerAvatar.character"])
        val copied = known.decodeFromJsonElement<PlayerSetting>(raw)
        val owner = backupJson.decodeFromString<CharacterCard>(File(local, "entities/character_cards").listFiles()!!.single().readText())
        assertEquals(PlayerCharacterReference(owner.id, owner.characters.single().id), copied.playerAvatar?.character)
        assertNotEquals(reference, copied.playerAvatar?.character)
    }
    @Test fun nestedUnknownCoverageSourceCannotRewriteTheRealUnit() = memoryUnknown("sourceId")
    @Test fun nestedUnknownCoverageTextCannotAddARealUnit() = memoryUnknown("text")
    @Test fun unknownNodesCannotBecomeMemoryProofNodes() = memoryUnknown("nodes")
    @Test fun repeatedUnknownDraftIdsDoNotFailIncomingValidation() = incomingDraftIdentity("authored-same", true)
    @Test fun blankUnknownDraftIdDoesNotFailIncomingValidation() = incomingDraftIdentity("", false)
    @Test fun duplicateDeclaredFormatIdsStillFailValidation() = runBlocking {
        val root = temporary.newFolder()
        val first = format(root, "same", "One", "first")
        write(root, "entities/format_cards/second-file.json", first.readText())
        val before = snapshot(root)
        var rejected = false
        try { BackupEntityValidator.validateTree(context(root), root, checkActive = {}) }
        catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("实体 ID")); rejected = true
        }
        assertTrue("declared entity ID uniqueness remains enforced", rejected)
        assertEquals(before, snapshot(root))
    }

    private fun incomingDraftIdentity(unknownId: String, two: Boolean) = runBlocking {
        val source = temporary.newFolder(); val local = temporary.newFolder(); card(source); session(source)
        val ids = if (two) listOf("session", "second-session") else listOf("session")
        for (id in ids) {
            if (id != "session") write(source, "entities/chat_sessions/$id.json", backupJson.encodeToString(
                ChatSession(id, "card", id, createdAt = 1, updatedAt = 2)))
            val draft = backupJson.encodeToJsonElement(ChatDraft(id, "draft:$id", updatedAt = 1)).jsonObject
            write(source, "entities/chat_drafts/$id.json", JsonObject(draft + ("id" to JsonPrimitive(unknownId))).toString())
        }
        restore(local, source, AppBackupSelection(characterIds = setOf("card"), sessions = ids.associateWith { BackupSessionChoice() }),
            AppBackupRestoreMode.UPDATE_EXISTING)
        val reader = ChatRepository(JsonFileStorage(context(local)))
        for (id in ids) {
            assertEquals("draft:$id", reader.getSessionDraft(id))
            assertEquals(JsonPrimitive(unknownId), backupJson.parseToJsonElement(File(local, "entities/chat_drafts/$id.json").readText()).jsonObject["id"])
        }
    }
    @Test fun packagedPlayerReferencesAgreeWithTheRestoredHeaderAndCard() = packagedPlayerReferences(AppBackupRestoreMode.ADD_COPIES)
    @Test fun packagedBindingsFollowTheExistingCardWhenUpdatedByName() = packagedPlayerReferences(AppBackupRestoreMode.UPDATE_EXISTING)
    @Test fun packagedCsvReferencesStillFollowTheirActualMessages() = packagedPlayerReferences(AppBackupRestoreMode.ADD_COPIES, true)

    @Test fun messagePackageRefExtensionSurvivesArchiveCopy() =
        packagedPlayerReferences(AppBackupRestoreMode.ADD_COPIES, messagePackageRef = buildJsonObject {
            put("fileName", "original")
            put("byteLength", 123)
        })

    private fun packagedPlayerReferences(mode: AppBackupRestoreMode, csv: Boolean = false,
        extension: JsonObject? = null, messagePackageRef: JsonObject? = null) = runBlocking {
        val source = temporary.newFolder(); val local = temporary.newFolder(); card(source); session(source)
        if (mode == AppBackupRestoreMode.UPDATE_EXISTING) {
            write(local, "entities/character_cards/local-card.json", backupJson.encodeToString(CharacterCard("local-card", "Synthetic",
                characters = listOf(CharacterInfo("local-person", "Person")), createdAt = 1, updatedAt = 2)))
        }
        val reference = PlayerCharacterReference("card", "person")
        val avatar = PlayerAvatar(PlayerAvatarSource.CHARACTER, character = reference)
        val profile = PlayerImageProfile(character = reference, positivePrompt = "synthetic_blue_eyes")
        val slot = SaveSlot(schemaVersion = 8, id = "slot", sessionId = "session", name = "Synthetic", createdAt = 1,
            playerAvatar = avatar, playerImageProfile = profile,
            packageRef = SaveSlotPackageRef("slot.cbsave", messageCount = if (csv) 2 else 1, ragChunkCount = if (csv) 1 else 0))
        val message = ChatMessage("message", "session", MessageRole.USER, "synthetic", createdAt = 1, updatedAt = 2)
        val packageFile = File(source, "save_slot_packages/slot.cbsave").also { it.parentFile!!.mkdirs() }
        ZipOutputStream(packageFile.outputStream()).use { zip ->
            fun put(name: String, text: String) { zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() }
            put("manifest.json", backupJson.encodeToString(slot))
            val row = backupJson.encodeToJsonElement(message).jsonObject.toMutableMap()
            if (extension != null) row["future"] = extension
            if (messagePackageRef != null) row["packageRef"] = messagePackageRef
            put("messages.jsonl", JsonObject(row).toString() + "\n" +
                if (csv) backupJson.encodeToString(message.copy(id = "second", content = "second body")) + "\n" else "")
            val chunk = VectorChunk("vector", ChunkSourceType.CHAT_MEMORY, "session", messageId = "message", content = "synthetic memory",
                embedding = listOf(0.25f), metadata = mapOf("messageIds" to "message,second",
                    ChatMemoryIndexPolicy.ACTION_CHOICE_SOURCE_IDS to "message,second", "sourceTurnIds" to "turn1,turn2", "free" to "message"), createdAt = 1)
            put("rag.jsonl", if (csv) backupJson.encodeToString(chunk) + "\n" else "")
            put("voices.jsonl", ""); put("voice_anchors.jsonl", "")
        }
        write(source, "entities/save_slots/slot.json", backupJson.encodeToString(slot.copy(packageRef = slot.packageRef!!.copy(byteLength = packageFile.length()))))
        restore(local, source, selectedSession(), mode)
        val card = known.decodeFromString<CharacterCard>(File(local, "entities/character_cards").listFiles()!!.single().readText())
        val header = known.decodeFromString<SaveSlot>(File(local, "entities/save_slots").listFiles()!!.single().readText())
        val ref = requireNotNull(header.packageRef)
        val restoredPackage = File(local, "save_slot_packages/" + ref.fileName)
        val manifest = ZipFile(restoredPackage).use { zip ->
            if (messagePackageRef != null) {
                val raw = zip.getInputStream(zip.getEntry("messages.jsonl")).bufferedReader().use { it.readText().trim() }
                assertEquals(messagePackageRef, backupJson.parseToJsonElement(raw).jsonObject["packageRef"])
            }
            known.decodeFromString<SaveSlot>(zip.getInputStream(zip.getEntry("manifest.json")).bufferedReader().use { it.readText() })
        }
        if (messagePackageRef != null) {
            assertNotEquals("slot.cbsave", ref.fileName)
            assertEquals("${header.id}.cbsave", ref.fileName)
            assertEquals(restoredPackage.length(), ref.byteLength)
            val inner = requireNotNull(manifest.packageRef)
            assertEquals(ref.fileName, inner.fileName)
            assertEquals(0L, inner.byteLength)
        }
        val expected = PlayerCharacterReference(card.id, card.characters.single().id)
        assertEquals("header binding", expected, header.playerAvatar?.character)
        assertEquals("package avatar binding", expected, manifest.playerAvatar?.character)
        assertEquals("package image binding", expected, manifest.playerImageProfile?.character)
        assertEquals(header.playerAvatar, manifest.playerAvatar)
        assertEquals(header.playerImageProfile, manifest.playerImageProfile)
        assertEquals("synthetic_blue_eyes", manifest.playerImageProfile?.positivePrompt)
        if (mode == AppBackupRestoreMode.UPDATE_EXISTING) assertEquals(PlayerCharacterReference("local-card", "local-person"), expected)
        if (csv) ZipFile(File(local, "save_slot_packages/" + header.packageRef!!.fileName)).use { zip ->
            val messages = zip.getInputStream(zip.getEntry("messages.jsonl")).bufferedReader().useLines { lines ->
                lines.filter(String::isNotBlank).map { known.decodeFromString<ChatMessage>(it) }.toList() }
            val chunk = known.decodeFromString<VectorChunk>(zip.getInputStream(zip.getEntry("rag.jsonl")).bufferedReader().use { it.readText().trim() })
            assertEquals(2, messages.size)
            assertEquals(messages.map { it.id }.joinToString(","), chunk.metadata["messageIds"])
            assertEquals(messages.map { it.id }.joinToString(","), chunk.metadata[ChatMemoryIndexPolicy.ACTION_CHOICE_SOURCE_IDS])
            assertEquals(messages.first().id, chunk.messageId)
            assertEquals(header.sessionId, chunk.sourceId)
            assertEquals("turn1,turn2", chunk.metadata["sourceTurnIds"])
            assertEquals("message", chunk.metadata["free"])
        }
        if (extension != null) ZipFile(File(local, "save_slot_packages/" + header.packageRef!!.fileName)).use { zip ->
            val raw = zip.getInputStream(zip.getEntry("messages.jsonl")).bufferedReader().use { it.readText().trim() }
            assertEquals(extension, backupJson.parseToJsonElement(raw).jsonObject["future"])
        }
        val coldRoot = temporary.newFolder()
        val cold = File(local, "save_slot_packages/" + header.packageRef!!.fileName).inputStream().use {
            SaveSlotPackageStorage(context(coldRoot)).importPackage(it, header.sessionId) { "Cold imported" }.slot
        }
        assertEquals(expected, cold.playerAvatar?.character)
        assertEquals(expected, cold.playerImageProfile?.character)
    }

    private fun memoryUnknown(kind: String, unknownValue: String? = null) = runBlocking {
        val source = temporary.newFolder(); val local = temporary.newFolder(); card(source); session(source)
        val leaf = MemoryNode("leaf", "session", MemoryTier.EPISODE, sourceTurnIds = listOf("turn"), content = "body",
            sourceHash = "leaf-proof", sourceHashes = mapOf("turn" to "evidence"),
            coverageHash = MemoryHashes.episodeCoverage(listOf("turn"), mapOf("turn" to "evidence"), "body"), createdAt = 1)
        val units = MemoryHashes.parentCoverageUnits(listOf(leaf))
        val parent = MemoryNode("parent", "session", MemoryTier.ARC, sourceTurnIds = leaf.sourceTurnIds, childIds = listOf(leaf.id),
            coverageUnits = units, content = "parent body", sourceHash = MemoryHashes.text("${leaf.id}:${leaf.sourceHash}"),
            coverageHash = MemoryHashes.parentCoverage(listOf(leaf), units), createdAt = 1)
        val raw = backupJson.encodeToJsonElement(parent).jsonObject
        val future = if (kind == "nodes") buildJsonObject {
            put("nodes", JsonArray(listOf(buildJsonObject { put("id", "unrelated"); put("childIds", JsonArray(listOf(JsonPrimitive("missing")))) })))
        } else buildJsonObject { put(kind, unknownValue ?: if (kind == "text") "authored nested text" else "not-a-child") }
        val extra = if (kind == "nodes") raw + ("future" to future) else raw + ("coverageUnits" to JsonArray(listOf(
            JsonObject(backupJson.encodeToJsonElement(units.single()).jsonObject + ("future" to future)))))
        write(source, "entities/memory_nodes/leaf.json", backupJson.encodeToString(leaf))
        write(source, "entities/memory_nodes/parent.json", JsonObject(extra).toString())
        restore(local, source, selectedSession(), AppBackupRestoreMode.ADD_COPIES)
        val nodes = File(local, "entities/memory_nodes").listFiles()!!.map { backupJson.parseToJsonElement(it.readText()).jsonObject }
        val copiedLeaf = nodes.single { it["tier"] == JsonPrimitive("EPISODE") }
        val copiedParent = nodes.single { it["tier"] == JsonPrimitive("ARC") }
        assertEquals("parent body", copiedParent["content"]!!.jsonPrimitive.content)
        assertEquals(copiedLeaf["id"], copiedParent["coverageUnits"]!!.jsonArray.single().jsonObject["sourceId"])
        assertEquals(future, if (kind == "nodes") copiedParent["future"] else copiedParent["coverageUnits"]!!.jsonArray.single().jsonObject["future"])
        val decodedLeaf = known.decodeFromJsonElement<MemoryNode>(copiedLeaf)
        val decodedParent = known.decodeFromJsonElement<MemoryNode>(copiedParent)
        assertEquals(MemoryHashes.parentCoverage(listOf(decodedLeaf), decodedParent.coverageUnits), decodedParent.coverageHash)
        assertEquals(listOf("turn"), decodedParent.sourceTurnIds)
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
        BackupEntityValidator.validateTree(context(local), File(incoming, "files"), checkActive = {})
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

    @Test fun captureLongUnknownRootIdPassesActualIncomingValidation() = runBlocking {
        val root = temporary.newFolder()
        val value = backupJson.encodeToJsonElement(ChatDraft("session", "  draft body\n  ", updatedAt = 1)).jsonObject
        val source = write(root, "entities/chat_drafts/session.json", JsonObject(value + ("id" to JsonPrimitive("x".repeat(32769)))).toString())
        val before = source.readBytes()
        BackupEntityValidator.validateTree(context(root), root, checkActive = {})
        assertArrayEquals(before, source.readBytes())
    }

    @Test fun captureLongUnknownNestedReferencePassesRealMergeCatalog() {
        val root = temporary.newFolder()
        val future = buildJsonObject { put("characterId", "x".repeat(32769)) }
        val source = format(root, "source", "Source", "body", mapOf("future" to future))
        val before = source.readBytes()
        val record = BackupMergeCatalog.read(root) {}.single()
        assertEquals("source", record.id)
        assertEquals("Source", record.name)
        assertArrayEquals(before, source.readBytes())
    }

    @Test fun captureLongUnknownDraftIdSurvivesRestoreAndColdRead() = runBlocking {
        val source = temporary.newFolder(); val local = temporary.newFolder(); card(source); session(source)
        val content = "  kept draft\nbody  "
        val extension = JsonPrimitive("x".repeat(32769))
        val value = backupJson.encodeToJsonElement(ChatDraft("session", content, updatedAt = 1)).jsonObject
        write(source, "entities/chat_drafts/session.json", JsonObject(value + ("id" to extension)).toString())
        restore(local, source, selectedSession(), AppBackupRestoreMode.ADD_COPIES)
        val session = known.decodeFromString<ChatSession>(File(local, "entities/chat_sessions").listFiles()!!.single().readText())
        assertEquals(content, ChatRepository(JsonFileStorage(context(local))).getSessionDraft(session.id))
        val file = File(local, "entities/chat_drafts").listFiles()!!.single()
        assertEquals(session.id + ".json", file.name)
        assertEquals(extension, backupJson.parseToJsonElement(file.readText()).jsonObject["id"])
    }

    @Test fun captureLongUnknownFormatReferenceSurvivesRealMerge() = runBlocking {
        val source = temporary.newFolder(); val local = temporary.newFolder()
        val retained = format(local, "retained", "Keep", "local body"); val before = retained.readBytes()
        val future = buildJsonObject { put("characterId", "x".repeat(32769)) }
        format(source, "incoming", "Incoming", "incoming body", mapOf("future" to future))
        restore(local, source, AppBackupSelection(globalOptions = setOf("resources")), AppBackupRestoreMode.ADD_COPIES)
        assertArrayEquals(before, retained.readBytes())
        val copied = File(local, "entities/format_cards").listFiles()!!.single { it.name != retained.name }
        assertEquals(future, backupJson.parseToJsonElement(copied.readText()).jsonObject["future"])
    }

    @Test fun captureLongUnknownPackageReferenceSurvivesRewriteAndColdImport() =
        packagedPlayerReferences(AppBackupRestoreMode.ADD_COPIES, extension = buildJsonObject { put("characterId", "x".repeat(32769)) })

    @Test fun captureLongUnknownMemorySourcePreservesCoverageProof() = memoryUnknown("sourceId", "x".repeat(32769))

    @Test fun captureDeclaredIdsKeepTheirOriginalBounds() = runBlocking {
        val root = temporary.newFolder()
        val source = format(root, "source", "Source", "body", mapOf("id" to JsonPrimitive("x".repeat(32769))))
        val before = source.readBytes()
        assertThrows(IllegalStateException::class.java) { runBlocking { BackupEntityValidator.validateTree(context(root), root, checkActive = {}) } }
        assertThrows(IllegalArgumentException::class.java) { BackupMergeCatalog.read(root) {} }
        assertArrayEquals(before, source.readBytes())
        val referenceRoot = temporary.newFolder()
        val reference = write(referenceRoot, "entities/chat_drafts/session.json", backupJson.encodeToString(ChatDraft("x".repeat(32769), "body", updatedAt = 1)))
        val referenceBefore = reference.readBytes()
        assertThrows(IllegalArgumentException::class.java) { BackupMergeCatalog.read(referenceRoot) {} }
        assertArrayEquals(referenceBefore, reference.readBytes())
    }

    @Test fun captureCancellationInsideUnknownValueKeepsOriginalAndPropagates() {
        val root = temporary.newFolder()
        val future = buildJsonObject { put("characterId", "x".repeat(32769)) }
        val file = format(root, "source", "Source", "body", mapOf("future" to future)); val before = file.readBytes()
        val cancellation = java.util.concurrent.CancellationException("synthetic cancellation")
        var checks = 0
        val thrown = assertThrows(java.util.concurrent.CancellationException::class.java) {
            BackupMergeCatalog.read(root) { if (++checks == 2) throw cancellation }
        }
        assertSame(cancellation, thrown)
        assertEquals(2, checks)
        assertArrayEquals(before, file.readBytes())
    }

    @Test fun captureExtraEqualLongUnknownValuesStillMatchByRealFingerprint() = longUnknownFingerprint(false)
    @Test fun captureExtraDifferentLongUnknownSuffixesKeepBothRecords() = longUnknownFingerprint(true)

    private fun longUnknownFingerprint(different: Boolean) = runBlocking {
        val source = temporary.newFolder(); val local = temporary.newFolder()
        val prefix = "x".repeat(32768)
        fun post(root: File, id: String, suffix: String): File {
            val post = MomentPost(id, "card", "session", senderName = "Synthetic", text = "keep body",
                scheduledAt = 1, generatedAt = 2, createdAt = 2, updatedAt = 2)
            val future = buildJsonObject { put("characterId", prefix + suffix) }
            return write(root, "entities/moment_posts/$id.json", JsonObject(backupJson.encodeToJsonElement(post).jsonObject +
                ("future" to future)).toString())
        }
        val retained = post(local, "local", "A"); val before = retained.readBytes()
        post(source, "incoming", if (different) "B" else "A")
        restore(local, source, AppBackupSelection(moments = true), AppBackupRestoreMode.UPDATE_EXISTING)
        val files = File(local, "entities/moment_posts").listFiles()!!.filter { it.extension == "json" }
        if (different) {
            assertEquals("different tails must not collapse after a bounded prefix", 2, files.size)
            assertArrayEquals("unmatched local record stays byte-identical", before, retained.readBytes())
            assertEquals(setOf(prefix + "A", prefix + "B"), files.map {
                backupJson.parseToJsonElement(it.readText()).jsonObject["future"]!!.jsonObject["characterId"]!!.jsonPrimitive.content
            }.toSet())
        } else {
            assertEquals(1, files.size)
            val raw = backupJson.parseToJsonElement(files.single().readText()).jsonObject
            assertEquals("local", raw["id"]!!.jsonPrimitive.content)
            assertEquals(prefix + "A", raw["future"]!!.jsonObject["characterId"]!!.jsonPrimitive.content)
            assertEquals("keep body", raw["text"]!!.jsonPrimitive.content)
        }
    }

    @Test fun captureExtraEnumDiscriminatorsAndIdentityGuardsRemainEffective() = runBlocking {
        val root = temporary.newFolder()
        write(root, "entities/vector_chunks/chunk.json", backupJson.encodeToString(VectorChunk("chunk",
            ChunkSourceType.CHARACTER_SETTING, "card", content = "synthetic", embedding = emptyList(), createdAt = 1)))
        write(root, "entities/edit_drafts/draft.json", backupJson.encodeToString(EditorDraft("draft", EditorDraftType.FORMAT_CARD,
            EditorDraftMode.EDIT, targetId = "format", draftSessionId = "draft-session", createdAt = 1, updatedAt = 1)))
        val before = snapshot(root)
        val records = BackupMergeCatalog.read(root) {}
        val identity = BackupMergeIdentity(true)
        identity.bind("character_cards", "card", "copied-card")
        identity.bind("format_cards", "format", "copied-format")
        identity.bind("chat_sessions", "card", "wrong-session")
        assertEquals("copied-card", identity.string(records.single { it.type == "vector_chunks" }, "card", listOf("sourceId")))
        assertEquals("copied-format", identity.string(records.single { it.type == "edit_drafts" }, "format", listOf("targetId")))
        assertEquals(before, snapshot(root))
        val blank = temporary.newFolder()
        format(blank, "empty", "Synthetic", "body", mapOf("id" to JsonPrimitive("  ")))
        val blankBefore = snapshot(blank)
        assertThrows(IllegalStateException::class.java) { runBlocking { BackupEntityValidator.validateTree(context(blank), blank, checkActive = {}) } }
        assertEquals(blankBefore, snapshot(blank))
        val duplicate = temporary.newFolder()
        format(duplicate, "one", "One", "body", mapOf("id" to JsonPrimitive("same")))
        format(duplicate, "two", "Two", "body", mapOf("id" to JsonPrimitive("same")))
        val duplicateBefore = snapshot(duplicate)
        assertThrows(IllegalStateException::class.java) { runBlocking { BackupEntityValidator.validateTree(context(duplicate), duplicate, checkActive = {}) } }
        assertEquals(duplicateBefore, snapshot(duplicate))
        val nested = temporary.newFolder()
        write(nested, "entities/chat_sessions/session.json", backupJson.encodeToString(ChatSession("session", "x".repeat(32769), "Synthetic", createdAt = 1, updatedAt = 1)))
        val nestedBefore = snapshot(nested)
        assertThrows(IllegalArgumentException::class.java) { BackupMergeCatalog.read(nested) {} }
        assertEquals(nestedBefore, snapshot(nested))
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
