package com.yuu18id.mangatranslator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MainActivityShareGuardTest {

    @Test
    fun isSafeExternalShareTarget_blocksInternalSandboxFilesAndPrivateSchemes() {
        val dataDir = File("build/tmp/test_app_sandbox").absoluteFile
        val filesDir = File(dataDir, "files")
        val cacheDir = File(dataDir, "cache")
        val protectedDirs = listOf(filesDir, cacheDir, dataDir)

        // Internal schemes or unexpected schemes blocked from external ACTION_SEND
        assertFalse(MainActivity.isSafeExternalShareTarget("history", "42", protectedDirs))
        assertFalse(MainActivity.isSafeExternalShareTarget("javascript", "alert(1)", protectedDirs))
        assertFalse(MainActivity.isSafeExternalShareTarget(null, "/sdcard/a.png", protectedDirs))

        // Content URIs allowed
        assertTrue(MainActivity.isSafeExternalShareTarget("content", "/external/images/123", protectedDirs))

        // File URIs inside private sandbox (including .. traversal) blocked
        assertFalse(MainActivity.isSafeExternalShareTarget("file", File(filesDir, "history/secret.png").absolutePath, protectedDirs))
        assertFalse(
            MainActivity.isSafeExternalShareTarget(
                "file",
                File(dataDir, "external/../files/datastore/prefs").absolutePath,
                protectedDirs
            )
        )

        // External file URI outside sandbox allowed
        val externalDir = File("build/tmp/external_dcim").absoluteFile
        assertTrue(
            MainActivity.isSafeExternalShareTarget(
                "file",
                File(externalDir, "manga_page.png").absolutePath,
                protectedDirs
            )
        )
    }
}
