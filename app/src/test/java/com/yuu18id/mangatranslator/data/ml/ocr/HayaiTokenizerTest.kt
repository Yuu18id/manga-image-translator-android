package com.yuu18id.mangatranslator.data.ml.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HayaiTokenizerTest {

    private fun resolveAssetTokenizerFile(): File? {
        val candidates = listOf(
            File("src/main/assets/models/hayai_tokenizer.json"),
            File("app/src/main/assets/models/hayai_tokenizer.json")
        )
        return candidates.firstOrNull { it.exists() }
    }

    @Test
    fun parseVocabFromJson_extractsBaseVocabAndAddedSpecialTokens() {
        val sampleJson = """
            {
              "added_tokens": [
                {"id": 16000, "content": "<pad>", "special": true},
                {"id": 16001, "content": "<bos>", "special": true},
                {"id": 16002, "content": "<eos>", "special": true},
                {"id": 16003, "content": "<unk>", "special": true}
              ],
              "model": {
                "type": "BPE",
                "vocab": {
                  "[PAD]": 0,
                  "[UNK]": 1,
                  "[BOS]": 2,
                  "[EOS]": 3,
                  "H": 43,
                  "e": 72,
                  "Ġw": 3365
                }
              }
            }
        """.trimIndent()

        val table = HayaiTokenizer.parseVocabFromJsonString(sampleJson)
        assertEquals(16004, table.size)
        assertEquals("H", table[43])
        assertEquals("Ġw", table[3365])
        assertEquals("<bos>", table[16001])
        assertEquals("<eos>", table[16002])
    }

    @Test
    fun decodeTokenIds_reassemblesSplitUtf8BytesAcrossTokensAndSkipsSpecials() {
        // Test splitting 3-byte UTF-8 sequence for "あ" (0xE3 0x81 0x82 -> ByteLevel "ã", "\u0121"='ġ' wait 0x81->U+0121? Let's use real ByteLevel mapping via helper)
        val b0 = HayaiTokenizer.byteToChar(0xE3)
        val b1 = HayaiTokenizer.byteToChar(0x81)
        val b2 = HayaiTokenizer.byteToChar(0x82)
        val table = arrayOfNulls<String>(16004)
        table[10] = "$b0$b1"
        table[11] = "$b2"
        table[12] = "!"
        table[16001] = "<bos>"
        table[16002] = "<eos>"

        val decoded = HayaiTokenizer.decodeTokenIds(
            tokenIds = listOf(16001L, 10L, 11L, 12L, 16002L),
            idToToken = table,
            bosTokenId = 16001L,
            eosTokenId = 16002L,
            padTokenId = 16000L,
            unkTokenId = 16003L
        )
        assertEquals("あ!", decoded)
    }

    @Test
    fun decodeTokenIds_matchesHuggingFaceGoldenOutputsAcrossLanguages() {
        val file = resolveAssetTokenizerFile() ?: return
        val table = HayaiTokenizer.parseVocabFromJsonString(file.readText(Charsets.UTF_8))

        fun decode(ids: List<Long>) = HayaiTokenizer.decodeTokenIds(
            tokenIds = ids,
            idToToken = table,
            bosTokenId = 16001L,
            eosTokenId = 16002L,
            padTokenId = 16000L,
            unkTokenId = 16003L
        )

        assertEquals("HELLO!", decode(listOf(1011L, 2025L, 50L, 4L, 16002L)))
        assertEquals("Hello world!", decode(listOf(16001L, 43L, 11169L, 82L, 3365L, 2033L, 9106L, 4L, 16002L)))
        assertEquals("おはよう世界", decode(listOf(15994L, 2673L)))
        assertEquals("안녕하세요", decode(listOf(693L, 1843L, 5886L)))
        assertEquals("你好世界", decode(listOf(3959L, 1503L, 2673L)))
        assertEquals("……ッ！", decode(listOf(863L, 369L, 371L)))
        // Verify internal spaces remain while outer padding is trimmed
        assertEquals("TV뿐이었다", decode(listOf(15981L)))
    }

    @Test
    fun isPunctuationToken_distinguishesEllipsisAndSymbolsFromContent() {
        val file = resolveAssetTokenizerFile() ?: return
        val table = HayaiTokenizer.parseVocabFromJsonString(file.readText(Charsets.UTF_8))

        assertTrue(HayaiTokenizer.isPunctuationToken(863L, table)) // ……
        assertTrue(HayaiTokenizer.isPunctuationToken(4L, table))   // !
        assertFalse(HayaiTokenizer.isPunctuationToken(15994L, table)) // おはよう
        assertFalse(HayaiTokenizer.isPunctuationToken(2673L, table))  // 世界
    }

    @Test
    fun buildPunctuationTable_matchesPerTokenEvaluationAcrossEntireVocab() {
        val file = resolveAssetTokenizerFile() ?: return
        val table = HayaiTokenizer.parseVocabFromJsonString(file.readText(Charsets.UTF_8))
        val cachedPunct = HayaiTokenizer.buildPunctuationTable(table)

        assertEquals(table.size, cachedPunct.size)
        for (id in table.indices) {
            if (table[id] == null) continue
            val expected = HayaiTokenizer.isPunctuationToken(id.toLong(), table)
            assertEquals("Mismatch at token id=$id raw=${table[id]}", expected, cachedPunct[id])
        }
    }
}
