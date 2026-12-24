package com.yuu18id.mangatranslator.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.ByteArrayOutputStream

class AppNavigationRouteTest {

    /**
     * Simulates Android's `Uri.decode(...)` single percent-decoding pass performed automatically
     * by AndroidX Navigation for `NavType.StringType` arguments (note: `+` is NOT turned into space).
     */
    private fun simulateAndroidUriDecode(encoded: String): String {
        val out = ByteArrayOutputStream(encoded.length)
        var i = 0
        while (i < encoded.length) {
            val ch = encoded[i]
            if (ch == '%' && i + 2 < encoded.length) {
                val hi = encoded[i + 1].digitToIntOrNull(16)
                val lo = encoded[i + 2].digitToIntOrNull(16)
                if (hi != null && lo != null) {
                    out.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            out.write(ch.toString().toByteArray(Charsets.UTF_8))
            i++
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    @Test
    fun translateRoute_returnsBareRouteForNullOrBlank() {
        assertEquals("translate", Screen.Translate.createRoute(null))
        assertEquals("translate", Screen.Translate.createRoute(""))
        assertEquals("translate", Screen.Translate.createRoute("   "))
    }

    @Test
    fun translateRoute_losslesslyRoundTripsSafAndSpecialCharUris() {
        val uris = listOf(
            "content://com.android.externalstorage.documents/document/primary%3ADownload%2FMy%20Manga%2F01.png",
            "content://media/external/images/media/100+42?foo=bar&baz=1#frag",
            "file:///storage/emulated/0/Manga/Chapter 1 + Bonus (100%)/ページ_01.png",
            "history:42"
        )

        for (uri in uris) {
            val route = Screen.Translate.createRoute(uri)
            val encodedArg = route.removePrefix("translate?imageUri=")
            assertFalse("Route query param must not contain raw '+'", encodedArg.contains('+'))
            assertFalse("Route query param must not contain raw '&'", encodedArg.contains('&'))
            assertFalse("Route query param must not contain raw '#'", encodedArg.contains('#'))
            assertEquals(uri, simulateAndroidUriDecode(encodedArg))
        }
    }
}
