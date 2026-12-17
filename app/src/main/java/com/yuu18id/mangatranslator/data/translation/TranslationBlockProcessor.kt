package com.yuu18id.mangatranslator.data.translation

import android.util.Log
import com.yuu18id.mangatranslator.BuildConfig
import com.yuu18id.mangatranslator.data.ml.CloudTranslator
import com.yuu18id.mangatranslator.data.textline.DictionaryFilter
import com.yuu18id.mangatranslator.data.textline.PostTranslationVerifier
import com.yuu18id.mangatranslator.data.textline.TextPostProcessor
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TranslatorConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared translation & post-verification pipeline used by both full pipeline runs
 * ([com.yuu18id.mangatranslator.domain.usecase.TranslateImageUseCase]) and fast text-only
 * retranslation ([com.yuu18id.mangatranslator.ui.translate.TranslateViewModel.retranslateTextOnly]).
 *
 * Ensures consistent pre-filtering, dots-only short-circuiting, verification against prompt
 * leakage/loops/script mismatch, and safe language fallback on rejected or blank blocks.
 */
@Singleton
class TranslationBlockProcessor @Inject constructor(
    private val dictionaryFilter: DictionaryFilter,
    private val textPostProcessor: TextPostProcessor,
    private val postTranslationVerifier: PostTranslationVerifier
) {
    companion object {
        private const val TAG = "MangaTranslator"
    }

    /**
     * Translates [blocks] using [translator] and verifies every resulting block.
     *
     * @param clearCustomFontSize When `true` (e.g. fast retranslation into a new language/engine),
     * clears previously auto-fitted `customFontSize` so [com.yuu18id.mangatranslator.data.rendering.CanvasTextRenderer]
     * recalculates font sizes to fit the new translation length instead of overflowing.
     */
    suspend fun translateAndVerify(
        blocks: List<TextBlock>,
        translator: CloudTranslator,
        config: TranslatorConfig,
        clearCustomFontSize: Boolean = false
    ): List<TextBlock> {
        if (blocks.isEmpty()) return emptyList()

        val manualOnlyIndices = mutableSetOf<Int>()
        val preFilteredBlocks = blocks.mapIndexed { idx, block ->
            if (block.isManualBounds && block.text.isBlank() && block.translatedText.isNotBlank()) {
                manualOnlyIndices.add(idx)
                block.copy(
                    translatedText = textPostProcessor.process(block.translatedText),
                    customFontSize = if (clearCustomFontSize) null else block.customFontSize
                )
            } else {
                block.copy(
                    text = dictionaryFilter.applyRules(block.text, emptyMap()),
                    translatedText = "",
                    customFontSize = if (clearCustomFontSize) null else block.customFontSize
                )
            }
        }

        val dotsOnlyIndices = mutableSetOf<Int>()
        val translatableBlocks = mutableListOf<TextBlock>()
        val translatableOrigIndices = mutableListOf<Int>()

        preFilteredBlocks.forEachIndexed { idx, block ->
            if (idx in manualOnlyIndices) {
                return@forEachIndexed
            } else if (TextPostProcessor.isDotsOnlyOrEmpty(block.text)) {
                safeLogWarn { "   Block $idx SKIPPED dots-only (\"${block.text}\"), not sending to translator" }
                dotsOnlyIndices.add(idx)
            } else {
                translatableOrigIndices.add(idx)
                translatableBlocks.add(block)
            }
        }

        safeLogInfo {
            "   Sending ${translatableBlocks.size}/${preFilteredBlocks.size} blocks to ${config.translatorType}... (skipped dots-only=${dotsOnlyIndices.size}, manual=${manualOnlyIndices.size})"
        }

        val translatedTranslatable = if (translatableBlocks.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                translator.translate(translatableBlocks, config)
            }
        } else {
            emptyList()
        }

        val translatedByOrigIdx = mutableMapOf<Int, TextBlock>()
        translatableOrigIndices.forEachIndexed { pos, origIdx ->
            if (pos < translatedTranslatable.size) {
                translatedByOrigIdx[origIdx] = translatedTranslatable[pos]
            }
        }

        val mergedBlocks = preFilteredBlocks.mapIndexed { idx, orig ->
            when {
                idx in manualOnlyIndices -> orig
                idx in dotsOnlyIndices -> orig.copy(translatedText = "", language = config.sourceLang)
                else -> translatedByOrigIdx[idx] ?: orig.copy(translatedText = "", language = config.sourceLang)
            }
        }

        return mergedBlocks.mapIndexed { index, block ->
            if (index in manualOnlyIndices) {
                return@mapIndexed block
            }
            if (block.translatedText.isNotBlank()) {
                val postProcessedText = textPostProcessor.process(block.translatedText, originalText = block.text)
                val verification = postTranslationVerifier.verify(block.text, postProcessedText, config.targetLang)
                if (verification.isValid) {
                    val finalTranslatedText = dictionaryFilter.applyRules(postProcessedText, emptyMap())
                    safeLogInfo { "   Block $index Result: Valid=true, Translated=\"$finalTranslatedText\"" }
                    block.copy(
                        translatedText = finalTranslatedText,
                        language = config.targetLang
                    )
                } else {
                    safeLogWarn { "   Block $index: Translation rejected (reason=${verification.reason}), text was \"$postProcessedText\"" }
                    block.copy(
                        translatedText = "",
                        language = config.sourceLang
                    )
                }
            } else {
                safeLogWarn { "   Block $index: Translator returned blank text, leaving untranslated" }
                block.copy(
                    translatedText = "",
                    language = config.sourceLang
                )
            }
        }
    }

    private inline fun safeLogInfo(msg: () -> String) {
        if (!BuildConfig.DEBUG) return
        try {
            Log.i(TAG, msg())
        } catch (_: Throwable) {}
    }

    private inline fun safeLogWarn(msg: () -> String) {
        if (!BuildConfig.DEBUG) return
        try {
            Log.w(TAG, msg())
        } catch (_: Throwable) {}
    }
}
