package com.yuu18id.mangatranslator.data.storage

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
}
