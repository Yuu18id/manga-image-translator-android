package com.yuu18id.mangatranslator

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yuu18id.mangatranslator.ui.theme.MangaTranslatorTheme
import com.yuu18id.mangatranslator.ui.translate.editor.EditorZoomBadge
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ComposeUiSmokeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun editorZoomBadge_rendersScaledLabelAndInvokesResetOnTap() {
        var resetClicks = 0
        composeRule.setContent {
            MangaTranslatorTheme {
                EditorZoomBadge(
                    scaleProvider = { 2.5f },
                    visibleProvider = { true },
                    onResetZoom = { resetClicks++ }
                )
            }
        }

        composeRule.onNodeWithText("2.5×").assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertEquals(1, resetClicks)
        }
    }
}
