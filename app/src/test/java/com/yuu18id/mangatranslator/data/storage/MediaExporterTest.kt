package com.yuu18id.mangatranslator.data.storage

import android.Manifest
import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaExporterTest {

    @Test
    fun testSanitizeFolderNameRemovesIllegalCharacters() {
        val folder = "One Piece: Chapter 1/Vol*2?\"<>|"
        val sanitized = MediaExporter.sanitizeFolderName(folder)
        assertEquals("One Piece_ Chapter 1_Vol_2_____", sanitized)
    }

    @Test
    fun testSanitizeFolderNameBlocksDirectoryTraversalDots() {
        assertEquals("", MediaExporter.sanitizeFolderName("."))
        assertEquals("", MediaExporter.sanitizeFolderName(".."))
        assertEquals("", MediaExporter.sanitizeFolderName("..."))
        assertEquals("Vol. 1", MediaExporter.sanitizeFolderName("Vol. 1"))
    }

    @Test
    fun testSanitizeFileNamePreservesValidExtension() {
        val name = "page_001.webp"
        val sanitized = MediaExporter.sanitizeFileName(name)
        assertEquals("page_001.webp", sanitized)

        val pngName = "page_002.png"
        val sanitizedPng = MediaExporter.sanitizeFileName(pngName)
        assertEquals("page_002.png", sanitizedPng)
    }

    @Test
    fun testSanitizeFileNameAppendsSourceExtensionWhenMissing() {
        val name = "chapter_page_01"
        val sanitizedWebp = MediaExporter.sanitizeFileName(name, sourceFilePath = "/data/cache/temp.webp")
        assertEquals("chapter_page_01.webp", sanitizedWebp)

        val sanitizedPng = MediaExporter.sanitizeFileName(name, sourceFilePath = "/data/cache/temp.png")
        assertEquals("chapter_page_01.png", sanitizedPng)
    }

    @Test
    fun testSanitizeFileNameReplacesIllegalCharacters() {
        val illegal = "image:part?1*2.png"
        val sanitized = MediaExporter.sanitizeFileName(illegal)
        assertEquals("image_part_1_2.png", sanitized)
    }

    @Test
    fun testSanitizeFileNameGeneratesFallbackForBlankOrDot() {
        val fallbackBlank = MediaExporter.sanitizeFileName("")
        assertTrue(fallbackBlank.startsWith("translated_") && fallbackBlank.endsWith(".png"))

        val fallbackDot = MediaExporter.sanitizeFileName(".hidden")
        assertTrue(fallbackDot.startsWith("translated_") && fallbackDot.endsWith(".png"))
    }

    @Test
    fun testFormatBatchPageFileNameProducesConciseZeroPaddedPageNumbers() {
        assertEquals("001", MediaExporter.formatBatchPageFileName(0))
        assertEquals("009", MediaExporter.formatBatchPageFileName(8))
        assertEquals("010", MediaExporter.formatBatchPageFileName(9))
        assertEquals("100", MediaExporter.formatBatchPageFileName(99))
        assertEquals("1005", MediaExporter.formatBatchPageFileName(1004))
        assertEquals("001", MediaExporter.formatBatchPageFileName(-2))

        assertEquals(
            "001.png",
            MediaExporter.sanitizeFileName(
                MediaExporter.formatBatchPageFileName(0),
                sourceFilePath = "/data/cache/trans_123.png"
            )
        )

        assertEquals(
            "001.webp",
            MediaExporter.sanitizeFileName(
                MediaExporter.formatBatchPageFileName(0),
                sourceFilePath = "/data/cache/trans_123.webp"
            )
        )
    }

    @Test
    fun findMatchingRecords_matchesCaseInsensitivelyAndIncludesPendingWithoutCrossFolderHits() {
        val records = listOf(
            MediaExporter.MediaStoreImageRecord(
                id = 10L,
                displayName = "001.PNG",
                relativePath = "Pictures/MangaTranslator/one piece/",
                mimeType = "image/png",
                isPending = false,
                mediaType = 0
            ),
            MediaExporter.MediaStoreImageRecord(
                id = 11L,
                displayName = "001.png",
                relativePath = "Pictures/MangaTranslator/One Piece",
                mimeType = "image/png",
                isPending = true,
                mediaType = 1
            ),
            MediaExporter.MediaStoreImageRecord(
                id = 12L,
                displayName = "001.png",
                relativePath = "Pictures/MangaTranslator/OtherManga/",
                mimeType = "image/png",
                isPending = false
            ),
            MediaExporter.MediaStoreImageRecord(
                id = 13L,
                displayName = "001 (1).png",
                relativePath = "Pictures/MangaTranslator/One Piece/",
                mimeType = "image/png",
                isPending = false
            )
        )

        val targetPath = MediaExporter.normalizeRelativePath("One Piece")
        val matches = MediaExporter.findMatchingRecords(records, targetPath, "001.png")

        assertEquals(listOf(10L, 11L), matches.map { it.id })
        assertEquals("Pictures/MangaTranslator", MediaExporter.normalizeRelativePath(null))
        assertEquals("Pictures/MangaTranslator", MediaExporter.normalizeRelativePath("  "))
    }

    @Test
    fun requiredExportPermission_selectsCorrectPermissionPerAndroidSdk() {
        assertEquals(
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
            MediaExporter.requiredExportPermission(Build.VERSION_CODES.P)
        )
        assertEquals(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            MediaExporter.requiredExportPermission(Build.VERSION_CODES.Q)
        )
        assertEquals(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            MediaExporter.requiredExportPermission(Build.VERSION_CODES.S_V2)
        )
        assertEquals(
            Manifest.permission.READ_MEDIA_IMAGES,
            MediaExporter.requiredExportPermission(Build.VERSION_CODES.TIRAMISU)
        )
        assertEquals(
            Manifest.permission.READ_MEDIA_IMAGES,
            MediaExporter.requiredExportPermission(Build.VERSION_CODES.VANILLA_ICE_CREAM)
        )
    }
}
