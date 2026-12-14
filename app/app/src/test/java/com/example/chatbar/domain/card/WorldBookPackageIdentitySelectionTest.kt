package com.example.chatbar.domain.card

import com.example.chatbar.data.local.entity.WorldBook
import org.junit.Test
import org.junit.Assert.*

class WorldBookPackageIdentitySelectionTest {
    private fun book(id: String, version: Int?) = WorldBook(id, id, sourcePresetKey = "source", sourcePresetVersion = version)
    @Test fun exactIdSelectsItsVersionRegardlessOfLocalOrder() {
        val v1 = book("v1", 1); val v2 = book("v2", 2)
        assertEquals(v2, WorldBookReusePolicy.findReusable(v2, listOf(v1, v2)))
    }
    @Test fun uniqueDeclaredVersionCanMatchADifferentLocalId() {
        val v1 = book("v1", 1); val v2 = book("v2", 2)
        assertEquals(v2, WorldBookReusePolicy.findReusable(book("remote", 2), listOf(v1, v2)))
    }
    @Test fun conflictingIdCannotOverrideAnExplicitDifferentVersion() {
        val v1 = book("v1", 1); val v2 = book("v2", 2)
        assertEquals(v2, WorldBookReusePolicy.findReusable(book("v1", 2), listOf(v1, v2)))
    }
    @Test fun ambiguousSameVersionWithoutAnIdMatchIsNotChosenByOrder() {
        assertNull(WorldBookReusePolicy.findReusable(book("remote", 2), listOf(book("a", 2), book("b", 2))))
    }
    @Test fun missingVersionWithoutMatchingIdIsNotChosenAmongSeveralLocalVersions() {
        assertNull(WorldBookReusePolicy.findReusable(book("remote", null), listOf(book("a", 1), book("b", 2))))
        assertEquals("b", WorldBookReusePolicy.findReusable(book("b", null), listOf(book("a", 1), book("b", 2)))?.id)
    }
    @Test fun singleMatchingSourceKeepsItsLocalEditEvenAcrossVersions() {
        val v1 = book("v1", 1); val v2 = book("v2", 2)
        assertEquals(v1, WorldBookReusePolicy.findReusable(v2, listOf(v1)))
    }
}
