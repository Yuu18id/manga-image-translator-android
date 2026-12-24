package com.yuu18id.mangatranslator.ui.translate.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorHistoryStackTest {

    @Test
    fun pushUndoRedo_restoresStatesAndClearsRedoOnNewBranch() {
        val stack = EditorHistoryStack<String>(maxSteps = 5)
        assertFalse(stack.canUndo)
        assertFalse(stack.canRedo)

        var state = "v0"
        stack.pushSnapshot(state)
        state = "v1"
        stack.pushSnapshot(state)
        state = "v2"

        assertTrue(stack.canUndo)
        assertFalse(stack.canRedo)

        state = stack.undo(state)!!
        assertEquals("v1", state)
        assertTrue(stack.canUndo)
        assertTrue(stack.canRedo)

        state = stack.undo(state)!!
        assertEquals("v0", state)
        assertFalse(stack.canUndo)
        assertTrue(stack.canRedo)
        assertNull(stack.undo(state))

        state = stack.redo(state)!!
        assertEquals("v1", state)

        // New edit after undo clears redo branch
        stack.pushSnapshot(state)
        state = "v1_branch"
        assertFalse(stack.canRedo)
        assertEquals("v1", stack.undo(state))
    }

    @Test
    fun pushSnapshot_evictsOldestBeyondMaxSteps() {
        val stack = EditorHistoryStack<Int>(maxSteps = 3)
        stack.pushSnapshot(0)
        stack.pushSnapshot(1)
        stack.pushSnapshot(2)
        stack.pushSnapshot(3)

        assertEquals(3, stack.undoCount)
        assertEquals(3, stack.undo(4))
        assertEquals(2, stack.undo(3))
        assertEquals(1, stack.undo(2))
        assertNull(stack.undo(1))
    }
}
