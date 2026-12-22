package com.yuu18id.mangatranslator.domain.model

import android.Manifest
import android.graphics.PointF
import android.graphics.RectF
import android.os.Build
import com.yuu18id.mangatranslator.data.storage.MediaExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextBlockAndHistoryGroupTest {

    @Test
    fun mergedBoundingBox_handlesNegativeCoordinatesProperlyWithoutFloatMinBug() {
        val quad = Quadrilateral(
            pts = listOf(
                PointF(-50f, -40f),
                PointF(-10f, -40f),
                PointF(-10f, -5f),
                PointF(-50f, -5f)
            )
        )
        val block = TextBlock(
            lines = listOf(quad),
            text = "src",
            boundingBox = RectF(0f, 0f, 10f, 10f),
            isManualBounds = false
        )

        val merged = block.mergedBoundingBox()
        assertEquals(-50f, merged.left, 0.001f)
        assertEquals(-40f, merged.top, 0.001f)
        assertEquals(-10f, merged.right, 0.001f)
        assertEquals(-5f, merged.bottom, 0.001f)
    }

    @Test
    fun equalsAndHashCode_accountForBubbleBoundsAndArrayColors() {
        val base = TextBlock(
            lines = emptyList(),
            text = "こんにちは",
            translatedText = "Hello",
            boundingBox = RectF(0f, 0f, 100f, 100f),
            bubbleBounds = RectF(10f, 20f, 90f, 80f)
        )
        val equalCopy = base.copy(
            fgColor = intArrayOf(0, 0, 0),
            bgColor = intArrayOf(255, 255, 255),
            bubbleBounds = RectF(10f, 20f, 90f, 80f)
        )
        val diffBubbleBounds = base.copy(bubbleBounds = RectF(12f, 20f, 90f, 80f))

        assertEquals(base, equalCopy)
        assertEquals(base.hashCode(), equalCopy.hashCode())
        assertNotEquals(base, diffBubbleBounds)
    }

    @Test
    fun groupHistoryItems_preservesAllItemsBeyond300WithoutTruncation() {
        val total = 360
        val items = (1..total).map { idx ->
            val batchId = if (idx <= 30) "ch1" else null
            TranslationHistoryItem(
                id = idx.toLong(),
                thumbnailPath = "/tmp/src_$idx.png",
                resultPath = "/tmp/out_$idx.png",
                sourceLang = Language.JPN,
                targetLang = Language.ENG,
                translatorType = TranslatorType.OPENAI,
                textBlockCount = 4,
                timestamp = 1_700_000_000_000L + idx,
                processingTimeMs = 1200L,
                batchId = batchId,
                batchName = if (batchId != null) "Chapter 1" else null,
                pageIndex = idx
            )
        }

        val grouped = TranslationHistoryGroup.groupHistoryItems(items)
        // 1 album of 30 pages + 330 singles = 331 visible groups (no 300-row cap)
        assertEquals(331, grouped.size)
        assertTrue(grouped.first() is TranslationHistoryGroup.Single)
        val album = grouped.filterIsInstance<TranslationHistoryGroup.Album>().single()
        assertEquals(30, album.pageCount)
    }

    @Test
    fun requiredExportPermissions_coversAndroid14SelectedPhotosAndLegacySdks() {
        val api34Perms = MediaExporter.requiredExportPermissions(Build.VERSION_CODES.UPSIDE_DOWN_CAKE).toSet()
        assertEquals(
            setOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED),
            api34Perms
        )
        assertEquals(
            listOf(Manifest.permission.READ_MEDIA_IMAGES),
            MediaExporter.requiredExportPermissions(Build.VERSION_CODES.TIRAMISU).toList()
        )
        assertEquals(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            MediaExporter.requiredExportPermission(Build.VERSION_CODES.S)
        )
        assertEquals(
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
            MediaExporter.requiredExportPermission(Build.VERSION_CODES.P)
        )
    }
}
