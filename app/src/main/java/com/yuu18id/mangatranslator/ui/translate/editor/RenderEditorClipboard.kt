package com.yuu18id.mangatranslator.ui.translate.editor

import android.graphics.RectF
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PasteSpec(
    val source: EditableRenderBlock,
    val pasteStepIndex: Int,
    val isSameSession: Boolean
)

/**
 * Process-scoped in-memory clipboard for Render Editor text boxes so users can copy a styled
 * bubble/SFX box on one page and paste it on the same or another page during the session.
 */
object RenderEditorClipboard {
    private val _copiedBlock = MutableStateFlow<EditableRenderBlock?>(null)
    val copiedBlock: StateFlow<EditableRenderBlock?> = _copiedBlock.asStateFlow()

    private var sourceSessionKey: Any? = null
    private var lastTargetSessionKey: Any? = null
    private var pasteCount: Int = 0

    fun copy(block: EditableRenderBlock, sourceSessionKey: Any? = null) {
        synchronized(this) {
            val snapshot = block.copy(
                originalText = "",
                bounds = RectF(block.bounds.left, block.bounds.top, block.bounds.right, block.bounds.bottom),
                fgColor = block.fgColor.copyOf(),
                bgColor = block.bgColor.copyOf(),
                lines = emptyList()
            )
            _copiedBlock.value = snapshot
            this.sourceSessionKey = sourceSessionKey
            this.lastTargetSessionKey = sourceSessionKey
            this.pasteCount = 0
        }
    }

    fun takeNextPasteSpec(targetSessionKey: Any? = null): PasteSpec? {
        synchronized(this) {
            val current = _copiedBlock.value ?: return null
            if (targetSessionKey != lastTargetSessionKey) {
                lastTargetSessionKey = targetSessionKey
                pasteCount = 0
            }
            pasteCount += 1
            val isSameSession = sourceSessionKey != null && sourceSessionKey == targetSessionKey
            return PasteSpec(
                source = current,
                pasteStepIndex = pasteCount,
                isSameSession = isSameSession
            )
        }
    }

    fun clear() {
        synchronized(this) {
            _copiedBlock.value = null
            sourceSessionKey = null
            lastTargetSessionKey = null
            pasteCount = 0
        }
    }
}
