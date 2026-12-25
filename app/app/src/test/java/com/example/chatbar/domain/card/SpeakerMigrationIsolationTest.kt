package com.example.chatbar.domain.card

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.repository.CharacterRepository
import com.example.chatbar.domain.chat.SaveSlotRestoreJournal
import java.io.File
import java.io.IOException
import java.io.FileDescriptor
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import com.example.chatbar.data.repository.WorldBookRepository
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implements
import org.robolectric.annotation.Implementation

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class SpeakerMigrationIsolationTest {
    @get:Rule val temp = TemporaryFolder()
    private val json = Json { ignoreUnknownKeys = true }
    private fun raw(id: String, time: Int) = """{ "id":"$id", "name":"Synthetic", "createdAt":1, "updatedAt":$time,
        "futureRoot":{"number":1e+05,"escaped":"\u0041"},
        "characters":[{"id":"a","name":"Alice","future":{"raw":true}},
        {"id":"b","name":"Alice","future":{"name":"unowned"}}] }"""
    private fun repeatedName(s: String) = s.replace("\"id\":\"b\",\"name\":\"Alice\"", "\"id\":\"b\",\"name\":\"ignored\",\"name\":\"Alice\"")
    private class Fixture(val root: File) {
        val context = object : ContextWrapper(null) {
            override fun getFilesDir() = root
            override fun getNoBackupFilesDir() = File(root, "no_backup").apply { mkdirs() }
        }
        val storage = JsonFileStorage(context)
        val repository = CharacterRepository(storage)
        fun card(id: String) = File(root, "entities/character_cards/$id.json")
        fun put(id: String, raw: String) = card(id).apply { parentFile!!.mkdirs(); writeText(raw) }
        fun state() = File(root, "entities/character_speaker_migration_state.json")
    }
    private fun fixture() = Fixture(temp.newFolder())
    private suspend fun checkStaleMigration(delete: Boolean) {
        val f = fixture()
        val bad = f.put("bad", "{broken")
        val broken = bad.readBytes()
        val target = f.put("target", raw("target", 30))
        f.put("next", raw("next", 10))
        f.repository.initialize()
        assertEquals(listOf("target", "next"), f.repository.getAll().map { it.id })
        val latest = raw("target", 40).replace("Synthetic", "Edited")
        if (delete) assertTrue(target.delete()) else target.writeText(latest)

        CharacterSpeakerMigration(f.storage, f.repository).run()
        assertTrue(f.state().isFile)
        val visible = f.repository.getAll()
        assertEquals(listOf("Alice", "Alice (2)"),
            visible.single { it.id == "next" }.characters.map { it.name })
        if (delete) {
            assertEquals(listOf("next"), visible.map { it.id })
            assertFalse(target.exists())
        } else {
            assertEquals("Edited", visible.single { it.id == "target" }.name)
            assertArrayEquals(latest.toByteArray(), target.readBytes())
        }
        WorldBookMigration(f.storage, f.repository, WorldBookRepository(f.storage)).run()
        assertTrue(File(f.root, "entities/world_book_migration_state.json").isFile)
        assertArrayEquals(broken, bad.readBytes())
    }

    @Test fun staleMigrationUpdatedWithBadNeighbor(): Unit = runBlocking { checkStaleMigration(false) }
    @Test fun staleMigrationDeletedWithBadNeighbor(): Unit = runBlocking { checkStaleMigration(true) }

    @Test fun resumedDeletionBeforeFirstReadAllowsHealthyRowsAndLaterMigrations(): Unit = runBlocking {
        val f = fixture()
        val bad = f.put("bad", "{broken")
        val broken = bad.readBytes()
        val healthy = f.put("healthy", raw("healthy", 30))
        val target = f.put("gone", raw("gone", 10))
        assertTrue(f.repository.deleteWhen("gone") { it.id == "gone" })
        assertFalse(target.exists())
        CharacterSpeakerMigration(f.storage, f.repository).run()
        assertEquals("healthy", f.repository.getAll().single().id)
        assertEquals(listOf("Alice", "Alice (2)"), f.repository.characters.first().single().characters.map { it.name })
        assertTrue(healthy.isFile)
        assertTrue(f.state().isFile)
        WorldBookMigration(f.storage, f.repository, WorldBookRepository(f.storage)).run()
        assertTrue(File(f.root, "entities/world_book_migration_state.json").isFile)
        assertFalse(target.exists())
        assertArrayEquals(broken, bad.readBytes())
    }

    @Test fun committedNamesSurviveUnreadableNeighborAndStartupContinues(): Unit = runBlocking {
        val f = fixture()
        val original = raw("healthy", 30)
        val good = f.put("healthy", original)
        val bad = f.put("bad", "{broken")
        val broken = bad.readBytes()
        CharacterSpeakerMigration(f.storage, f.repository).run()
        assertEquals(original.replace("\"id\":\"b\",\"name\":\"Alice\"", "\"id\":\"b\",\"name\":\"Alice (2)\""), good.readText())
        assertArrayEquals(broken, bad.readBytes())
        val row = f.repository.characters.first().single()
        assertEquals(listOf("Alice", "Alice (2)"), row.characters.map { it.name })
        assertEquals(row, CharacterRepository(JsonFileStorage(f.context)).getById("healthy", requireReadable = true))
        assertEquals(1, json.parseToJsonElement(f.state().readText()).jsonObject.getValue("migratedCards").jsonPrimitive.int)
        assertTrue(f.repository.refreshWarning.first()?.contains("角色卡变更已保存") == true)
        WorldBookMigration(f.storage, f.repository, WorldBookRepository(f.storage)).run()
        assertTrue(File(f.root, "entities/world_book_migration_state.json").isFile)
        assertArrayEquals(broken, bad.readBytes())
        assertEquals(row, f.repository.getAll().single())
        bad.writeText(raw("bad", 20))
        f.repository.save(f.repository.getById("bad", requireReadable = true)!!)
        assertNull(f.repository.refreshWarning.first())
        assertEquals(setOf("healthy", "bad"), f.repository.characters.first().map { it.id }.toSet())
    }

    @Test fun unreadableCurrentCardDoesNotPublishAMigrationOrRefreshWarning(): Unit = runBlocking {
        val f = fixture()
        val good = f.put("healthy", raw("healthy", 30))
        f.repository.initialize()
        val before = f.repository.characters.first()
        good.writeText("{unreadable")
        val failure = runCatching { CharacterSpeakerMigration(f.storage, f.repository).run() }.exceptionOrNull()
        assertTrue(failure is IOException || failure is kotlinx.serialization.SerializationException)
        assertEquals("{unreadable", good.readText())
        assertEquals(before, f.repository.characters.first())
        assertNull(f.repository.refreshWarning.first())
        assertFalse(f.state().exists())
    }

    private suspend fun verifyIsolation(f: Fixture, refused: String) {
        val first = raw("before", 30)
        val last = raw("after", 10)
        f.put("before", first); val bad = f.put("bad", refused); f.put("after", last)
        // Exercise the production DTO reader, not a separately parsed JSON tree.
        assertEquals(listOf("Alice", "Alice"), f.repository.getById("bad", requireReadable = true)!!.characters.map { it.name })
        val before = bad.readBytes()
        CharacterSpeakerMigration(f.storage, f.repository).run()
        assertArrayEquals(before, bad.readBytes())
        for ((id, original) in listOf("before" to first, "after" to last)) {
            assertEquals(original.replace("\"id\":\"b\",\"name\":\"Alice\"", "\"id\":\"b\",\"name\":\"Alice (2)\""), f.card(id).readText())
            assertEquals(listOf("Alice", "Alice (2)"), f.repository.getById(id)!!.characters.map { it.name })
        }
        val state = json.parseToJsonElement(f.state().readText()).jsonObject
        assertEquals(2, state.getValue("migratedCards").jsonPrimitive.int)
        assertEquals(1, state.getValue("skippedCards").jsonPrimitive.int)
        assertFalse(f.card("bad").parentFile!!.listFiles()!!.any { it.extension == "tmp" })
    }
    @Test fun repeatedNameKeysPreserveOriginalAndContinueBothNeighborCards(): Unit = runBlocking {
        verifyIsolation(fixture(), repeatedName(raw("bad", 20)))
    }
    @Test fun repeatedRootCharactersKeysPreserveBothRawArraysAndContinue(): Unit = runBlocking {
        val s = raw("bad", 20).replace("\"characters\":[", "\"characters\":[],\"characters\":[")
        verifyIsolation(fixture(), s)
    }
    @Test fun escapedRepeatedNameKeyIsAlsoIsolated(): Unit = runBlocking {
        val s = repeatedName(raw("bad", 20)).replace("\"name\":\"ignored\"", "\"na\\u006de\":\"ignored\"")
        verifyIsolation(fixture(), s)
    }
    @Test @Config(shadows = [HostDirectoryOs::class])
    fun restoreJournalCanCommitOtherRowsWithoutChangingRefusedCard(): Unit = runBlocking {
        val f = fixture(); var recovered = false
        SaveSlotRestoreJournal.run(f.context, { recovered = true }) {
            verifyIsolation(f, repeatedName(raw("bad", 20)))
        }
        assertFalse(recovered)
        assertEquals(listOf("Alice", "Alice (2)"), CharacterRepository(JsonFileStorage(f.context)).getById("after")!!.characters.map { it.name })
        assertFalse(File(f.context.noBackupFilesDir, "save-slot-restore/active").exists())
    }
    @Test @Config(shadows = [HostDirectoryOs::class])
    fun realFailureAfterRefusedCardStillRollsBackOtherRows(): Unit = runBlocking {
        val f = fixture(); val bad = repeatedName(raw("bad", 20)); var recovered = false
        assertThrows(IOException::class.java) { runBlocking {
            SaveSlotRestoreJournal.run(f.context, { recovered = true }) {
                verifyIsolation(f, bad)
                throw IOException("synthetic failure after migration")
            }
        } }
        assertTrue(recovered)
        assertEquals(bad, f.card("bad").readText())
        assertEquals(raw("before", 30), f.card("before").readText())
        assertEquals(raw("after", 10), f.card("after").readText())
        assertFalse(File(f.context.noBackupFilesDir, "save-slot-restore/active").exists())
    }
    @Test fun skippedCardIsRetriedAfterColdOpenAndCanLaterMigrate(): Unit = runBlocking {
        val f = fixture(); val s = repeatedName(raw("bad", 20)); val file = f.put("bad", s)
        repeat(2) {
            val cold = JsonFileStorage(f.context)
            CharacterSpeakerMigration(cold, CharacterRepository(cold)).run()
            assertEquals(s, file.readText())
            val state = json.parseToJsonElement(f.state().readText()).jsonObject
            assertEquals(1, state.getValue("skippedCards").jsonPrimitive.int)
            assertEquals(0, state.getValue("migratedCards").jsonPrimitive.int)
        }
        // A later explicit repair is only a synthetic input change, not this migration's action.
        file.writeText(raw("bad", 20))
        val cold = JsonFileStorage(f.context)
        CharacterSpeakerMigration(cold, CharacterRepository(cold)).run()
        assertEquals(listOf("Alice", "Alice (2)"), CharacterRepository(JsonFileStorage(f.context)).getById("bad")!!.characters.map { it.name })
        assertEquals(0, json.parseToJsonElement(f.state().readText()).jsonObject.getValue("skippedCards").jsonPrimitive.int)
    }
    @Test fun alreadyUniqueCardWithRepeatedKeysRemainsByteIdentical(): Unit = runBlocking {
        val f = fixture(); val s = repeatedName(raw("bad", 20)).replace("\"name\":\"ignored\",\"name\":\"Alice\"", "\"name\":\"ignored\",\"name\":\"Bob\"")
        val file = f.put("bad", s)
        CharacterSpeakerMigration(f.storage, f.repository).run()
        assertEquals(s, file.readText())
        assertEquals(listOf("Alice", "Bob"), f.repository.getById("bad")!!.characters.map { it.name })
    }
    @Test fun cancelledAdmissionPropagatesWithoutPublishingSuccessState(): Unit = runBlocking {
        val f = fixture(); val original = raw("normal", 20); val file = f.put("normal", original)
        f.repository.initialize()
        var cancellationObserved = false
        val child = launch(start = CoroutineStart.UNDISPATCHED) {
            currentCoroutineContext().cancel()
            try {
                CharacterSpeakerMigration(f.storage, f.repository).run()
                fail("cancelled migration must not return normally")
            } catch (error: CancellationException) {
                cancellationObserved = true
                throw error
            }
        }
        child.join(); assertTrue(child.isCancelled); assertTrue(cancellationObserved)
        assertEquals(original, file.readText()); assertFalse(f.state().exists())
    }
    @Test fun genuineStorageStateFailureStillPropagates(): Unit = runBlocking {
        val f = fixture(); f.put("unique", raw("unique", 20).replace("\"id\":\"b\",\"name\":\"Alice\"", "\"id\":\"b\",\"name\":\"Bob\""))
        assertTrue(f.state().mkdirs())
        File(f.state(), "keep.txt").writeText("synthetic obstruction")
        assertThrows(IOException::class.java) { runBlocking { CharacterSpeakerMigration(f.storage, f.repository).run() } }
        assertEquals("synthetic obstruction", File(f.state(), "keep.txt").readText())
    }

    /** Robolectric's default Os.open uses FileInputStream and cannot open directories.
     * Bridge only the directory sync calls to the host filesystem, keeping the actual
     * restore wrapper, journal capture/moves/recovery and migration code unchanged.
     * This is not proof of Android kernel fsync behavior. */
    @Implements(android.system.Os::class)
    class HostDirectoryOs {
        companion object {
            private val channels = java.util.IdentityHashMap<FileDescriptor, FileChannel>()
            @JvmStatic @Implementation
            fun open(path: String, flags: Int, mode: Int): FileDescriptor {
                require(File(path).isDirectory && flags == android.system.OsConstants.O_RDONLY && mode == 0)
                val fd = FileDescriptor()
                channels[fd] = FileChannel.open(File(path).toPath(), StandardOpenOption.READ)
                return fd
            }
            @JvmStatic @Implementation
            fun fsync(fd: FileDescriptor) { requireNotNull(channels[fd]).force(true) }
            @JvmStatic @Implementation
            fun close(fd: FileDescriptor) { requireNotNull(channels.remove(fd)).close() }
        }
    }
}
