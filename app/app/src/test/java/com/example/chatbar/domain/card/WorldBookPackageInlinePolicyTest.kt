package com.example.chatbar.domain.card

import com.example.chatbar.data.local.entity.WorldBook
import com.example.chatbar.data.local.entity.WorldBookEntry
import org.junit.Assert.*
import org.junit.Test

class WorldBookPackageInlinePolicyTest {
    private fun book(id: String = "book", version: Int = 1, text: String = "BODY") = WorldBook(
        id, "Book", entries = listOf(WorldBookEntry("entry", content = text, constant = true)),
        sourcePresetKey = "source", sourcePresetVersion = version, createdAt = 1, updatedAt = 1)

    @Test fun sameSourceVersionsAndSameIdVersionChangesRemainDistinct() {
        val explicit = book("v2", 2, "V2")
        val inline = book("v1", 1, "V1")
        assertEquals(listOf(explicit, inline), WorldBookReusePolicy.packagedDependencies(listOf(explicit), inline))
        val reusedId = inline.copy(id = explicit.id)
        assertEquals(listOf(explicit, reusedId), WorldBookReusePolicy.packagedDependencies(listOf(explicit), reusedId))
    }

    @Test fun sameVersionDifferentIdsAreNotProofOfEquivalence() {
        val first = book("first"); val second = first.copy(id = "second")
        assertEquals(listOf(first, second), WorldBookReusePolicy.packagedDependencies(listOf(first), second))
    }

    @Test fun sameIdPayloadOrEnabledDifferencesRemainDistinct() {
        val first = book()
        val changes = listOf(first.copy(entries = listOf(first.entries.single().copy(content = "OTHER"))),
            first.copy(entries = listOf(first.entries.single().copy(enabled = false))))
        changes.forEach { second ->
            assertEquals(listOf(first, second), WorldBookReusePolicy.packagedDependencies(listOf(first), second))
        }
    }

    @Test fun equivalentInlineAndExplicitDeclarationsKeepOneOriginal() {
        val first = book()
        val second = first.copy(name = " Book ", createdAt = 9, updatedAt = 10,
            entries = listOf(first.entries.single().copy(id = "regenerated-entry")))
        val result = WorldBookReusePolicy.packagedDependencies(listOf(first, second), second)
        assertEquals(1, result.size); assertSame(first, result.single())
        assertEquals("entry", first.entries.single().id)
    }

    @Test fun noSourceAndAbsentInlineKeepNormalSelectionRules() {
        val first = book().copy(sourcePresetKey = null, sourcePresetVersion = null)
        val different = first.copy(entries = listOf(first.entries.single().copy(content = "OTHER")))
        assertEquals(listOf(first, different), WorldBookReusePolicy.packagedDependencies(listOf(first), different))
        val equivalent = first.copy(sourcePresetKey = " ", sourcePresetVersion = 99)
        assertEquals(listOf(first), WorldBookReusePolicy.packagedDependencies(listOf(first), equivalent))
        assertSame(first, WorldBookReusePolicy.packagedDependencies(emptyList(), first).single())
        assertEquals(listOf(first), WorldBookReusePolicy.packagedDependencies(listOf(first), null))
        assertTrue(WorldBookReusePolicy.packagedDependencies(emptyList(), null).isEmpty())
    }
}
