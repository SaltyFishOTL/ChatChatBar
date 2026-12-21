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

    @Test fun aPayloadTieCannotBeResolvedByOrderOrByAnotherClaim() {
        val a = book("a", 2).copy(description = "A")
        val b = book("b", 2).copy(description = "B")
        val remote = a.copy(id = "remote")
        val other = b.copy(id = "other")
        val duplicate = a.copy(id = "duplicate")
        assertEquals(listOf(null, b), WorldBookReusePolicy.reusablePackagedDependencies(
            listOf(remote, other), listOf(a, b, duplicate)))
        assertEquals(listOf(a, null), WorldBookReusePolicy.reusablePackagedDependencies(
            listOf(a, remote), listOf(duplicate, a)))
        assertEquals(listOf(null, b), WorldBookReusePolicy.reusablePackagedDependencies(
            listOf(remote, other), listOf(a.copy(description = "edited"), b)))
    }

    @Test fun unversionedFallbackNeedsUniqueContentInTheUnversionedGroup() {
        val unknown = book("shared", null).copy(description = "A")
        val specific = book("shared", 1).copy(description = "B")
        val local = specific.copy(description = "local edit")
        val copy = unknown.copy(id = "saved")
        fun resolve(vararg others: WorldBook) = WorldBookReusePolicy.reusablePackagedDependencies(
            listOf(unknown, specific), listOf(local, *others))
        assertEquals(listOf(copy, local), resolve(copy))
        assertEquals(listOf(null, local), resolve(copy.copy(sourcePresetVersion = 2)))
        assertEquals(listOf(null, local), resolve(copy.copy(description = "edited")))
        assertEquals(listOf(null, local), resolve(copy, copy.copy(id = "duplicate")))
    }
}
