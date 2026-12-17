package com.yuu18id.mangatranslator.data.ml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnnxModelManagerSessionSlotTest {

    @Test
    fun sessionSlot_closesImmediatelyWhenIdle() {
        var closeCount = 0
        val slot = OnnxModelManager.SessionSlot("session") { closeCount++ }

        assertTrue(slot.requestClose())
        assertEquals(1, closeCount)
    }

    @Test
    fun sessionSlot_defersCloseUntilLastActiveLeaseReleases() {
        var closeCount = 0
        val slot = OnnxModelManager.SessionSlot("session") { closeCount++ }

        slot.acquire()
        slot.acquire()

        // Released while two active borrowers exist -> must stay open
        assertFalse(slot.requestClose())
        assertEquals(0, closeCount)

        // First borrower finishes -> still 1 active borrower
        assertFalse(slot.release())
        assertEquals(0, closeCount)

        // Final borrower finishes -> closed exactly once
        assertTrue(slot.release())
        assertEquals(1, closeCount)
    }
}
