package com.yuu18id.mangatranslator.ui.translate.editor

import androidx.compose.runtime.mutableStateListOf

/**
 * Bounded Compose-observable Undo/Redo snapshot stack for interactive editors.
 */
internal class EditorHistoryStack<T>(
    private val maxSteps: Int = 30
) {
    private val undoSnapshots = mutableStateListOf<T>()
    private val redoSnapshots = mutableStateListOf<T>()

    val canUndo: Boolean get() = undoSnapshots.isNotEmpty()
    val canRedo: Boolean get() = redoSnapshots.isNotEmpty()
    val undoCount: Int get() = undoSnapshots.size
    val redoCount: Int get() = redoSnapshots.size

    fun pushSnapshot(current: T) {
        if (undoSnapshots.size >= maxSteps) {
            undoSnapshots.removeAt(0)
        }
        undoSnapshots.add(current)
        redoSnapshots.clear()
    }

    fun undo(current: T): T? {
        if (undoSnapshots.isEmpty()) return null
        val previous = undoSnapshots.removeAt(undoSnapshots.lastIndex)
        if (redoSnapshots.size >= maxSteps) {
            redoSnapshots.removeAt(0)
        }
        redoSnapshots.add(current)
        return previous
    }

    fun redo(current: T): T? {
        if (redoSnapshots.isEmpty()) return null
        val next = redoSnapshots.removeAt(redoSnapshots.lastIndex)
        if (undoSnapshots.size >= maxSteps) {
            undoSnapshots.removeAt(0)
        }
        undoSnapshots.add(current)
        return next
    }

    fun clear() {
        undoSnapshots.clear()
        redoSnapshots.clear()
    }
}
