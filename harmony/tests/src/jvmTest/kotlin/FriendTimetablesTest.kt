package com.xjtu.toolbox.social

import kotlin.test.*

class FriendTimetablesTest {
    private val a = "friendTestA"
    private val b = "friendTestB"
    private var live = true
    private val first = FriendTimetables.forAccount(a) { live }
    private val second = FriendTimetables.forAccount(b) { true }

    @BeforeTest @AfterTest fun clean() {
        FriendTimetables.clearAccount(a)
        FriendTimetables.clearAccount(b)
    }

    @Test fun replacementPreservesSelectionOnlyForSameTerm() {
        val id = assertNotNull(first.save("A", "1", emptyList())).id
        first.overlayId = id
        assertEquals(id, first.save("A", "1", emptyList())?.id)
        assertNotEquals(id, first.save("A", "2", emptyList())?.id)
        assertEquals(2, first.all().size)
        assertEquals(id, FriendTimetables.forAccount(a) { true }.overlayId)
        first.delete(id)
        assertNull(first.overlayId)
        assertEquals("2", first.all().single().term)
    }

    @Test fun retiredHostCannotReadOrChangeEitherAccount() {
        val id = assertNotNull(first.save("A", "1", emptyList())).id
        first.overlayId = id
        live = false
        assertNull(first.save("late", "2", emptyList()))
        first.delete(id)
        first.overlayId = null
        assertNull(first.overlayId)
        assertTrue(first.all().isEmpty())
        assertTrue(second.all().isEmpty())
        val restored = FriendTimetables.forAccount(a) { true }
        assertEquals(id, restored.overlayId)
        assertEquals(id, restored.all().single().id)
    }

    @Test fun punctuationDoesNotMergeAccounts() {
        val left = FriendTimetables.forAccount("fixture-A") { true }
        val right = FriendTimetables.forAccount("fixture_A") { true }
        try {
            left.save("A", "1", emptyList())
            right.save("B", "1", emptyList())
            assertEquals("A", left.all().single().name)
            FriendTimetables.clearAccount("fixture-A")
            assertEquals("B", right.all().single().name)
        } finally {
            FriendTimetables.clearAccount("fixture-A")
            FriendTimetables.clearAccount("fixture_A")
        }
    }

    @Test fun wipeOnlyRemovesSelectedAccount() {
        first.overlayId = first.save("A", "1", emptyList())?.id
        second.overlayId = second.save("B", "1", emptyList())?.id
        FriendTimetables.clearAccount(a)
        assertTrue(first.all().isEmpty())
        assertNull(first.overlayId)
        assertEquals(second.all().single().id, second.overlayId)
    }
}
