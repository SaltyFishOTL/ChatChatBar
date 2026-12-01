package com.example.chatbar.domain.chat

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SaveSlotRestoreJournalTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun coldRecoveryRestoresReplacedAndDeletedFilesAndRemovesIncomingMedia() {
        val files = temp.newFolder("files")
        val journalRoot = temp.newFolder("journal")
        val oldMessage = files.original("entities/chat_messages/a.json", "old message")
        val oldVoice = files.original("entities/generated_voice_messages/old.json", "old voice")
        val oldMemory = files.original("entities/memory_session_states/a.json", "old state")
        val newMedia = files.resolve("images/save_slots/new.png").also { requireNotNull(it.parentFile).mkdirs() }
        val journal = SaveSlotRestoreJournal(files, journalRoot) {}
        journal.begin()
        listOf(oldMessage, oldVoice, oldMemory).forEach(journal::captureEntity)
        journal.capture(newMedia)
        oldMessage.writeText("new message")
        oldVoice.delete()
        oldMemory.writeText("new state")
        newMedia.writeText("new image")

        val restarted = SaveSlotRestoreJournal(files, journalRoot) {}
        assertEquals(setOf("chat_messages", "generated_voice_messages", "memory_session_states"), restarted.recover())
        assertEquals("old message", oldMessage.readText())
        assertEquals("old voice", oldVoice.readText())
        assertEquals("old state", oldMemory.readText())
        assertFalse(newMedia.exists())
        assertTrue(restarted.recover().isEmpty())
    }

    @Test fun committedRestoreSurvivesRestart() {
        val files = temp.newFolder("files")
        val journalRoot = temp.newFolder("journal")
        val message = files.original("entities/chat_messages/a.json", "old")
        val journal = SaveSlotRestoreJournal(files, journalRoot) {}
        journal.begin()
        journal.captureEntity(message)
        message.writeText("new")
        journal.commit()
        assertTrue(SaveSlotRestoreJournal(files, journalRoot) {}.recover().isEmpty())
        assertEquals("new", message.readText())
    }

    private fun File.original(path: String, text: String): File = resolve(path).also {
        requireNotNull(it.parentFile).mkdirs()
        it.writeText(text)
    }
}
