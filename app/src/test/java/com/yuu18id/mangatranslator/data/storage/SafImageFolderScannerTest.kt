package com.yuu18id.mangatranslator.data.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafImageFolderScannerTest {

    @Test
    fun isSupportedImageDocument_acceptsRasterImagesAndOctetStreamRasterExtensions() {
        assertTrue(SafImageFolderScanner.isSupportedImageDocument("001.jpg", "image/jpeg"))
        assertTrue(SafImageFolderScanner.isSupportedImageDocument("002.png", "image/png"))
        assertTrue(SafImageFolderScanner.isSupportedImageDocument("003.webp", "image/webp"))
        assertTrue(SafImageFolderScanner.isSupportedImageDocument("004.avif", "image/avif"))
        assertTrue(SafImageFolderScanner.isSupportedImageDocument("005.WEBP", "application/octet-stream"))
        assertTrue(SafImageFolderScanner.isSupportedImageDocument("006.jpeg", null))
    }

    @Test
    fun isSupportedImageDocument_rejectsDirectoriesHiddenFilesMetadataAndNonRasterFiles() {
        assertFalse(SafImageFolderScanner.isSupportedImageDocument("SubChapter", "vnd.android.document/directory"))
        assertFalse(SafImageFolderScanner.isSupportedImageDocument("icon.svg", "image/svg+xml"))
        assertFalse(SafImageFolderScanner.isSupportedImageDocument(".nomedia", "application/octet-stream"))
        assertFalse(SafImageFolderScanner.isSupportedImageDocument("._001.jpg", "image/jpeg"))
        assertFalse(SafImageFolderScanner.isSupportedImageDocument(".DS_Store", null))
        assertFalse(SafImageFolderScanner.isSupportedImageDocument("__MACOSX", "vnd.android.document/directory"))
        assertFalse(SafImageFolderScanner.isSupportedImageDocument("notes.txt", "text/plain"))
        assertFalse(SafImageFolderScanner.isSupportedImageDocument("chapter.cbz", "application/octet-stream"))
        assertFalse(SafImageFolderScanner.isSupportedImageDocument("   ", "image/jpeg"))
    }

    @Test
    fun extractFallbackFolderName_parsesTreeDocumentIdsCleanly() {
        assertEquals("Ch 05", SafImageFolderScanner.extractFallbackFolderName("primary:Download/Manga/Ch 05"))
        assertEquals("Vol_2", SafImageFolderScanner.extractFallbackFolderName("1234-ABCD:Doujin/Vol_2/"))
        assertEquals("RawFolder", SafImageFolderScanner.extractFallbackFolderName("primary:RawFolder"))
        assertEquals("Folder 10", SafImageFolderScanner.extractFallbackFolderName("raw:/storage/emulated/0/Download/Folder 10"))
        assertNull(SafImageFolderScanner.extractFallbackFolderName("primary:"))
        assertNull(SafImageFolderScanner.extractFallbackFolderName("primary"))
        assertNull(SafImageFolderScanner.extractFallbackFolderName("msf:1042"))
        assertNull(SafImageFolderScanner.extractFallbackFolderName("msd:98"))
        assertNull(SafImageFolderScanner.extractFallbackFolderName("primary:Download/."))
        assertNull(SafImageFolderScanner.extractFallbackFolderName(null))
    }

    @Test
    fun sanitizeFolderTitle_rejectsDotAndRootPlaceholders() {
        assertEquals("100% Uncensored Ch.1", SafImageFolderScanner.sanitizeFolderTitle("  100% Uncensored Ch.1/ "))
        assertNull(SafImageFolderScanner.sanitizeFolderTitle("."))
        assertNull(SafImageFolderScanner.sanitizeFolderTitle(".."))
        assertNull(SafImageFolderScanner.sanitizeFolderTitle("primary"))
        assertNull(SafImageFolderScanner.sanitizeFolderTitle("   "))
    }
}
