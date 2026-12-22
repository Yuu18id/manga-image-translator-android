package com.yuu18id.mangatranslator

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yuu18id.mangatranslator.ui.theme.MangaTranslatorTheme
import com.yuu18id.mangatranslator.ui.theme.detectViewportPinchPanGestures
import com.yuu18id.mangatranslator.ui.translate.editor.EditorZoomBadge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test
    fun detectViewportPinchPanGestures_keepsFiniteOffsetsAfterPinchAndPanLift() {
        var scale by mutableFloatStateOf(1f)
        var offsetX by mutableFloatStateOf(0f)
        var offsetY by mutableFloatStateOf(0f)

        composeRule.setContent {
            MangaTranslatorTheme {
                Box(
                    modifier = Modifier
                        .size(300.dp)
                        .testTag("viewport")
                        .pointerInput(Unit) {
                            detectViewportPinchPanGestures(
                                scaleProvider = { scale },
                                offsetXProvider = { offsetX },
                                offsetYProvider = { offsetY },
                                containerSizeProvider = { IntSize(600, 600) },
                                imageSizeProvider = { Size(600f, 600f) },
                                onTransformChange = { nextScale, nextX, nextY ->
                                    scale = nextScale
                                    offsetX = nextX
                                    offsetY = nextY
                                }
                            )
                        }
                )
            }
        }

        composeRule.onNodeWithTag("viewport").performTouchInput {
            pinch(
                start0 = Offset(width * 0.45f, height * 0.5f),
                end0 = Offset(width * 0.10f, height * 0.5f),
                start1 = Offset(width * 0.55f, height * 0.5f),
                end1 = Offset(width * 0.90f, height * 0.5f)
            )
        }
        composeRule.runOnIdle {
            assertTrue("Expected scale > 1.2f after pinch-out, got $scale", scale > 1.2f)
            assertTrue("Expected finite offsets after pinch UP, got ($offsetX, $offsetY)", offsetX.isFinite() && offsetY.isFinite())
        }

        composeRule.onNodeWithTag("viewport").performTouchInput {
            swipeLeft()
        }
        composeRule.runOnIdle {
            assertTrue("Expected finite offsets after zoomed pan UP, got ($offsetX, $offsetY)", offsetX.isFinite() && offsetY.isFinite())
        }
    }
}
