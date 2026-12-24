package com.yuu18id.mangatranslator.data.ml.ocr

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure-Kotlin ByteLevel BPE decoder for Hayai OCR (`tokenizer.json`).
 *
 * All 16,000 BPE vocab entries use standard GPT-2 byte-to-unicode mapping plus 4 added special tokens
 * (`<pad>=16000`, `<bos>=16001`, `<eos>=16002`, `<unk>=16003`), allowing lossless UTF-8 decoding
 * without any native tokenizer runtime dependency.
 */
@Singleton
class HayaiTokenizer @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val TAG = "MangaTranslator"
        private const val TOKENIZER_ASSET_PATH = "models/hayai_tokenizer.json"
        private const val TOKENIZER_FILENAME = "hayai_tokenizer.json"

        const val DEFAULT_PAD_TOKEN_ID = 16000L
        const val DEFAULT_BOS_TOKEN_ID = 16001L
        const val DEFAULT_EOS_TOKEN_ID = 16002L
        const val DEFAULT_UNK_TOKEN_ID = 16003L

        private val LEGACY_SPECIAL_IDS = setOf(0L, 1L, 2L, 3L)
        private val SPECIAL_TOKEN_STRINGS = setOf(
            "[PAD]", "[UNK]", "[BOS]", "[EOS]",
            "<pad>", "<bos>", "<eos>", "<unk>"
        )

        private val byteToUnicodeChar: CharArray = CharArray(256)
        private val unicodeCharToByte: IntArray = IntArray(512) { -1 }

        init {
            val baseBytes = ArrayList<Int>(256)
            for (b in '!'.code..'~'.code) baseBytes.add(b)
            for (b in 0xA1..0xAC) baseBytes.add(b)
            for (b in 0xAE..0xFF) baseBytes.add(b)

            val isBase = BooleanArray(256)
            for (b in baseBytes) {
                isBase[b] = true
                byteToUnicodeChar[b] = b.toChar()
                unicodeCharToByte[b] = b
            }

            var nextCode = 256
            for (b in 0 until 256) {
                if (!isBase[b]) {
                    val ch = nextCode.toChar()
                    byteToUnicodeChar[b] = ch
                    unicodeCharToByte[nextCode] = b
                    nextCode++
                }
            }
        }

        internal fun byteToChar(byteVal: Int): Char = byteToUnicodeChar[byteVal and 0xFF]

        internal fun charToByte(ch: Char): Int {
            val code = ch.code
            return if (code < unicodeCharToByte.size) unicodeCharToByte[code] else -1
        }

        internal fun parseVocabFromJsonString(jsonStr: String): Array<String?> {
            val root = Json.parseToJsonElement(jsonStr).jsonObject
            val modelVocab = root["model"]?.jsonObject?.get("vocab")?.jsonObject
                ?: throw IllegalArgumentException("Missing model.vocab in hayai_tokenizer.json")
            val addedTokens = root["added_tokens"]?.jsonArray

            var maxId = -1
            for ((_, v) in modelVocab) {
                val id = v.jsonPrimitive.int
                if (id > maxId) maxId = id
            }
            if (addedTokens != null) {
                for (elem in addedTokens) {
                    val id = elem.jsonObject["id"]?.jsonPrimitive?.int ?: continue
                    if (id > maxId) maxId = id
                }
            }
            if (maxId < 0) return emptyArray()

            val table = arrayOfNulls<String>(maxId + 1)
            for ((token, v) in modelVocab) {
                val id = v.jsonPrimitive.int
                if (id in table.indices) {
                    table[id] = token
                }
            }
            if (addedTokens != null) {
                for (elem in addedTokens) {
                    val obj = elem.jsonObject
                    val id = obj["id"]?.jsonPrimitive?.int ?: continue
                    val content = obj["content"]?.jsonPrimitive?.content ?: continue
                    if (id in table.indices) {
                        table[id] = content
                    }
                }
            }
            return table
        }

        internal fun decodeTokenIds(
            tokenIds: List<Long>,
            idToToken: Array<String?>,
            bosTokenId: Long = DEFAULT_BOS_TOKEN_ID,
            eosTokenId: Long = DEFAULT_EOS_TOKEN_ID,
            padTokenId: Long = DEFAULT_PAD_TOKEN_ID,
            unkTokenId: Long = DEFAULT_UNK_TOKEN_ID
        ): String {
            if (tokenIds.isEmpty() || idToToken.isEmpty()) return ""
            val bytes = ByteArrayOutputStream(tokenIds.size * 4)
            for (rawId in tokenIds) {
                if (rawId == bosTokenId || rawId == eosTokenId || rawId == padTokenId || rawId == unkTokenId || rawId in LEGACY_SPECIAL_IDS) {
                    continue
                }
                if (rawId < 0L || rawId >= idToToken.size.toLong()) continue
                val idx = rawId.toInt()
                val token = idToToken[idx] ?: continue
                if (token in SPECIAL_TOKEN_STRINGS) continue

                for (ch in token) {
                    val b = charToByte(ch)
                    if (b >= 0) {
                        bytes.write(b)
                    } else {
                        bytes.write(ch.toString().toByteArray(Charsets.UTF_8))
                    }
                }
            }
            return String(bytes.toByteArray(), Charsets.UTF_8).trim()
        }

        internal fun buildPunctuationTable(idToToken: Array<String?>): BooleanArray {
            if (idToToken.isEmpty()) return BooleanArray(0)
            val table = BooleanArray(idToToken.size)
            val bytes = ByteArrayOutputStream(64)
            for (idx in idToToken.indices) {
                val raw = idToToken[idx] ?: continue
                if (raw in SPECIAL_TOKEN_STRINGS) {
                    table[idx] = true
                    continue
                }
                bytes.reset()
                for (ch in raw) {
                    val b = charToByte(ch)
                    if (b >= 0) {
                        bytes.write(b)
                    } else {
                        bytes.write(ch.toString().toByteArray(Charsets.UTF_8))
                    }
                }
                val decoded = String(bytes.toByteArray(), Charsets.UTF_8).trim()
                table[idx] = isDecodedPunctuationOrEmpty(decoded)
            }
            return table
        }

        private fun isDecodedPunctuationOrEmpty(decoded: String): Boolean {
            if (decoded.isEmpty()) return true
            for (c in decoded) {
                when (c) {
                    '…', '・', '.', '･', '°', '。', '·', '、', ',', '!', '！', '?', '？',
                    ':', '：', ';', '；', '-', '—', '–', '~', '～', '「', '」', '『', '』',
                    '（', '）', '(', ')', '[', ']', '/', '|', ' ' -> continue
                    else -> return false
                }
            }
            return true
        }

        internal fun isPunctuationToken(
            tokenId: Long,
            idToToken: Array<String?>,
            bosTokenId: Long = DEFAULT_BOS_TOKEN_ID,
            eosTokenId: Long = DEFAULT_EOS_TOKEN_ID,
            padTokenId: Long = DEFAULT_PAD_TOKEN_ID,
            unkTokenId: Long = DEFAULT_UNK_TOKEN_ID
        ): Boolean {
            if (tokenId == bosTokenId || tokenId == eosTokenId || tokenId == padTokenId || tokenId == unkTokenId || tokenId in LEGACY_SPECIAL_IDS) {
                return true
            }
            if (tokenId < 0L || tokenId >= idToToken.size.toLong()) return false
            val idx = tokenId.toInt()
            val raw = idToToken[idx] ?: return false
            if (raw in SPECIAL_TOKEN_STRINGS) return true

            val decoded = decodeTokenIds(
                tokenIds = listOf(tokenId),
                idToToken = idToToken,
                bosTokenId = bosTokenId,
                eosTokenId = eosTokenId,
                padTokenId = padTokenId,
                unkTokenId = unkTokenId
            )
            return isDecodedPunctuationOrEmpty(decoded)
        }
    }

    @Volatile
    private var idToToken: Array<String?> = emptyArray()

    @Volatile
    private var punctuationTable: BooleanArray = BooleanArray(0)

    @Volatile
    private var loadAttempted: Boolean = false

    @Synchronized
    fun ensureLoaded() {
        if (idToToken.isNotEmpty() || loadAttempted) return
        loadAttempted = true
        try {
            val stream = runCatching { context.assets.open(TOKENIZER_ASSET_PATH) }.getOrNull()
                ?: File(context.filesDir, "models/$TOKENIZER_FILENAME").takeIf { it.exists() }?.inputStream()
                ?: context.getExternalFilesDir("models")?.let { File(it, TOKENIZER_FILENAME) }?.takeIf { it.exists() }?.inputStream()

            if (stream != null) {
                val jsonText = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val parsed = parseVocabFromJsonString(jsonText)
                punctuationTable = buildPunctuationTable(parsed)
                idToToken = parsed
                Log.i(TAG, "✓ HayaiTokenizer loaded ${idToToken.size} ByteLevel BPE tokens")
            } else {
                Log.w(TAG, "⚠ $TOKENIZER_FILENAME not found in assets or model storage")
            }
        } catch (e: Exception) {
            Log.e(TAG, "❌ Failed to load $TOKENIZER_FILENAME: ${e.message}", e)
        }
    }

    fun decode(
        tokenIds: List<Long>,
        bosTokenId: Long = DEFAULT_BOS_TOKEN_ID,
        eosTokenId: Long = DEFAULT_EOS_TOKEN_ID,
        padTokenId: Long = DEFAULT_PAD_TOKEN_ID,
        unkTokenId: Long = DEFAULT_UNK_TOKEN_ID
    ): String {
        ensureLoaded()
        return decodeTokenIds(
            tokenIds = tokenIds,
            idToToken = idToToken,
            bosTokenId = bosTokenId,
            eosTokenId = eosTokenId,
            padTokenId = padTokenId,
            unkTokenId = unkTokenId
        )
    }

    fun isPunctuationToken(
        tokenId: Long,
        bosTokenId: Long = DEFAULT_BOS_TOKEN_ID,
        eosTokenId: Long = DEFAULT_EOS_TOKEN_ID,
        padTokenId: Long = DEFAULT_PAD_TOKEN_ID,
        unkTokenId: Long = DEFAULT_UNK_TOKEN_ID
    ): Boolean {
        ensureLoaded()
        if (tokenId == bosTokenId || tokenId == eosTokenId || tokenId == padTokenId || tokenId == unkTokenId || tokenId in LEGACY_SPECIAL_IDS) {
            return true
        }
        val idx = tokenId.toInt()
        val table = punctuationTable
        return idx in table.indices && table[idx]
    }
}
