package com.yuu18id.mangatranslator.ui.settings

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OpenSourceLicensesAssetTest {

    private fun resolveAssetsDir(): File {
        val candidates = listOf(
            File("src/main/assets"),
            File("app/src/main/assets")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/assets from ${File(".").absolutePath}")
    }

    @Test
    fun allLicenseAssetsExistAndAreNonEmpty() {
        val assetsDir = resolveAssetsDir()
        for (doc in LicenseNoticeDoc.entries) {
            val file = File(assetsDir, doc.assetPath)
            assertTrue("Expected license asset to exist: ${file.absolutePath}", file.isFile)
            val content = file.readText(Charsets.UTF_8)
            assertTrue("Expected license asset to be non-empty: ${doc.assetPath}", content.isNotBlank())
        }
    }

    @Test
    fun bundledNoticesMentionAllModelsAndFonts() {
        val assetsDir = resolveAssetsDir()
        val notices = File(assetsDir, LicenseNoticeDoc.NOTICES.assetPath).readText(Charsets.UTF_8)
        val requiredEntries = listOf(
            "ogkalu_detector_v4_s_int8.onnx",
            "hayai_prefill_int8.onnx",
            "hayai_decode_int8.onnx",
            "comic_text_mask.onnx",
            "aot_inpainter.onnx",
            "YourHighschoolCrush-Regular.otf",
            "Mango.otf",
            "Apache License 2.0",
            "MIT License",
            "SIL Open Font License",
            "GNU General Public License v3.0"
        )
        for (expected in requiredEntries) {
            assertTrue("THIRD_PARTY_NOTICES.txt must mention '$expected'", notices.contains(expected))
        }
    }
}
