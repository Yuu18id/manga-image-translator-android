package com.yuu18id.mangatranslator.data.repository

import android.graphics.PointF
import android.graphics.RectF
import com.yuu18id.mangatranslator.domain.model.DetectorType
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.Quadrilateral
import com.yuu18id.mangatranslator.ui.translate.editor.EditableBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsAndStorageHelpersTest {

    @Test
    fun parseStoredSourceLang_preservesAutoDetectNullInsteadOfRevertingToJapanese() {
        assertEquals(Language.JPN, SettingsRepositoryImpl.parseStoredSourceLang(null))
        assertNull(SettingsRepositoryImpl.parseStoredSourceLang(SettingsRepositoryImpl.SOURCE_LANG_AUTO))
        assertNull(SettingsRepositoryImpl.parseStoredSourceLang(""))
        assertEquals(Language.KOR, SettingsRepositoryImpl.parseStoredSourceLang("KOR"))
        assertEquals(Language.CHS, SettingsRepositoryImpl.parseStoredSourceLang("CHS"))
    }

    @Test
    fun buildHistoryFileKey_generatesUniqueKeysEvenWithinSameMillisecond() {
        val keys = (0 until 20).map {
            HistoryRepositoryImpl.buildHistoryFileKey(1700000000000L)
        }
        assertEquals("Keys generated at the same timestamp must be collision-free", 20, keys.distinct().size)
        assertNotEquals(keys[0], keys[1])
    }

    @Test
    fun buildHistoryImageFileName_usesLosslessPngExtension() {
        val key = "1700000000000_abcd1234"
        assertEquals("orig_${key}.png", HistoryRepositoryImpl.buildHistoryImageFileName("orig", key))
        assertEquals("trans_${key}.png", HistoryRepositoryImpl.buildHistoryImageFileName("trans", key))
        assertEquals("inpaint_${key}.png", HistoryRepositoryImpl.buildHistoryImageFileName("inpaint", key))
    }

    @Test
    fun editableBoxMoveBy_handlesOversizedBoxesWithoutIllegalArgumentException() {
        val oversized = EditableBox(
            id = 1,
            pts = listOf(
                PointF(10f, 10f),
                PointF(510f, 10f),
                PointF(510f, 510f),
                PointF(10f, 510f)
            )
        )
        val moved = oversized.moveBy(dx = 20f, dy = -5f, boundW = 300f, boundH = 300f)
        val rect = moved.boundingRect()
        assertEquals(0f, rect.left, 0.01f)
        assertEquals(0f, rect.top, 0.01f)
    }

    @Test
    fun parseStoredDetectorType_mapsValidAndLegacyValuesSafely() {
        assertEquals(DetectorType.CTD, SettingsRepositoryImpl.parseStoredDetectorType(null))
        assertEquals(DetectorType.CTD, SettingsRepositoryImpl.parseStoredDetectorType(""))
        assertEquals(DetectorType.CTD, SettingsRepositoryImpl.parseStoredDetectorType("DBNET"))
        assertEquals(DetectorType.CTD, SettingsRepositoryImpl.parseStoredDetectorType("CTD"))
        assertEquals(DetectorType.OGKALU, SettingsRepositoryImpl.parseStoredDetectorType("OGKALU"))
    }

    @Test
    fun editableBox_preservesBlockLevelMetadataAndDropsStaleBubbleBoundsOnMoveAway() {
        val quad = Quadrilateral.fromBlockBounds(
            left = 100f,
            top = 100f,
            right = 180f,
            bottom = 160f,
            prob = 0.85f,
            bubbleBounds = RectF(80f, 80f, 200f, 180f)
        )
        val box = EditableBox.fromQuadrilateral(1, quad)
        val roundTripped = box.toQuadrilateral()
        assertEquals(true, roundTripped.isBlockLevel)
        assertEquals(80f, roundTripped.bubbleBounds!!.left, 0.01f)

        val movedFarAway = box.moveBy(dx = 400f, dy = 400f, boundW = 1000f, boundH = 1000f)
        val movedQuad = movedFarAway.toQuadrilateral()
        assertEquals(true, movedQuad.isBlockLevel)
        assertNull(movedQuad.bubbleBounds)
    }
}
