package com.yuu18id.mangatranslator.data.rendering

import android.graphics.Typeface
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile

/**
 * Immutable Unicode code-point coverage set extracted from an OpenType/TrueType `cmap` table.
 * Checking this directly avoids Android `Paint.hasGlyph()` false positives caused by system font fallbacks.
 */
class FontGlyphCoverage private constructor(
    private val starts: IntArray,
    private val ends: IntArray
) {
    fun hasCodePoint(codePoint: Int): Boolean {
        var low = 0
        var high = starts.size - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val s = starts[mid]
            if (codePoint < s) {
                high = mid - 1
            } else if (codePoint > ends[mid]) {
                low = mid + 1
            } else {
                return true
            }
        }
        return false
    }

    companion object {
        val EMPTY = FontGlyphCoverage(IntArray(0), IntArray(0))

        internal fun fromRanges(ranges: List<IntRange>): FontGlyphCoverage {
            if (ranges.isEmpty()) return EMPTY
            val sorted = ranges
                .filter { !it.isEmpty() }
                .sortedWith(compareBy<IntRange> { it.first }.thenBy { it.last })
            if (sorted.isEmpty()) return EMPTY

            val mergedStarts = ArrayList<Int>(sorted.size)
            val mergedEnds = ArrayList<Int>(sorted.size)
            var curStart = sorted[0].first
            var curEnd = sorted[0].last
            for (i in 1 until sorted.size) {
                val r = sorted[i]
                if (r.first <= curEnd + 1) {
                    if (r.last > curEnd) curEnd = r.last
                } else {
                    mergedStarts.add(curStart)
                    mergedEnds.add(curEnd)
                    curStart = r.first
                    curEnd = r.last
                }
            }
            mergedStarts.add(curStart)
            mergedEnds.add(curEnd)
            return FontGlyphCoverage(mergedStarts.toIntArray(), mergedEnds.toIntArray())
        }
    }
}

data class TextFontFallback(
    val primaryCoverage: FontGlyphCoverage,
    val fallbackTypeface: Typeface?,
    val fallbackCoverage: FontGlyphCoverage,
    val fallbackSizeScale: Float = 1.0f
) {
    fun resolveFallbackTextSize(baseFontSize: Float): Float =
        resolveScaledTextSize(baseFontSize, fallbackSizeScale)

    fun resolveFallbackLetterSpacing(baseLetterSpacing: Float): Float =
        resolveCompensatedLetterSpacing(baseLetterSpacing, fallbackSizeScale)

    companion object {
        fun resolveScaledTextSize(baseFontSize: Float, scale: Float): Float {
            if (!scale.isFinite() || scale <= 0.01f) return baseFontSize
            return baseFontSize * scale
        }

        fun resolveCompensatedLetterSpacing(baseLetterSpacing: Float, scale: Float): Float {
            if (baseLetterSpacing == 0f || !scale.isFinite() || scale <= 0.01f) {
                return baseLetterSpacing
            }
            return baseLetterSpacing / scale
        }
    }
}

object OpenTypeCmapReader {
    private const val TAG_CMAP = 0x636D6170 // 'cmap'

    fun readCoverage(stream: InputStream): FontGlyphCoverage {
        val bytes = stream.readBytes()
        return readCoverage(bytes)
    }

    fun readCoverage(bytes: ByteArray): FontGlyphCoverage {
        if (bytes.size < 12) return FontGlyphCoverage.EMPTY
        val numTables = readU16(bytes, 4)
        var cmapOffset = -1
        var cmapLength = 0

        for (i in 0 until numTables) {
            val recordOffset = 12 + i * 16
            if (recordOffset + 16 > bytes.size) break
            val tag = readI32(bytes, recordOffset)
            if (tag == TAG_CMAP) {
                cmapOffset = readU32(bytes, recordOffset + 8).toInt()
                cmapLength = readU32(bytes, recordOffset + 12).toInt()
                break
            }
        }
        if (cmapOffset < 0 || cmapOffset + 4 > bytes.size) return FontGlyphCoverage.EMPTY
        val cmapEnd = minOf(bytes.size, cmapOffset + maxOf(cmapLength, 4))

        val numSubtables = readU16(bytes, cmapOffset + 2)
        var bestFormat12Offset = -1
        var bestFormat12Priority = -1
        var bestFormat4Offset = -1
        var bestFormat4Priority = -1

        for (i in 0 until numSubtables) {
            val entryOffset = cmapOffset + 4 + i * 8
            if (entryOffset + 8 > cmapEnd) break
            val platformId = readU16(bytes, entryOffset)
            val encodingId = readU16(bytes, entryOffset + 2)
            val subOffset = readU32(bytes, entryOffset + 4).toInt()
            val absOffset = cmapOffset + subOffset
            if (absOffset < cmapOffset || absOffset + 2 > cmapEnd) continue

            val format = readU16(bytes, absOffset)
            val priority = subtablePriority(platformId, encodingId)
            when (format) {
                12 -> if (priority > bestFormat12Priority) {
                    bestFormat12Priority = priority
                    bestFormat12Offset = absOffset
                }
                4 -> if (priority > bestFormat4Priority) {
                    bestFormat4Priority = priority
                    bestFormat4Offset = absOffset
                }
            }
        }

        val ranges = when {
            bestFormat12Offset >= 0 -> parseFormat12(bytes, bestFormat12Offset, cmapEnd)
            bestFormat4Offset >= 0 -> parseFormat4(bytes, bestFormat4Offset, cmapEnd)
            else -> emptyList()
        }
        return FontGlyphCoverage.fromRanges(ranges)
    }

    private fun subtablePriority(platformId: Int, encodingId: Int): Int = when {
        platformId == 3 && encodingId == 10 -> 4
        platformId == 0 && encodingId == 4 -> 3
        platformId == 3 && encodingId == 1 -> 2
        platformId == 0 && encodingId == 3 -> 1
        else -> 0
    }

    private fun parseFormat12(bytes: ByteArray, offset: Int, limit: Int): List<IntRange> {
        if (offset + 16 > limit) return emptyList()
        val maxPossibleGroups = ((limit - (offset + 16)) / 12).coerceAtLeast(0)
        val rawNumGroups = readU32(bytes, offset + 12)
        val numGroups = rawNumGroups.coerceIn(0L, maxPossibleGroups.toLong()).toInt()
        val ranges = ArrayList<IntRange>(numGroups)
        var cursor = offset + 16
        for (i in 0 until numGroups) {
            if (cursor + 12 > limit) break
            val startCode = readU32(bytes, cursor)
            val endCode = readU32(bytes, cursor + 4)
            val startGlyphId = readU32(bytes, cursor + 8)
            val effectiveStart = if (startGlyphId == 0L) startCode + 1L else startCode
            if (effectiveStart <= endCode && effectiveStart in 0L..0x10FFFFL && endCode <= 0x10FFFFL) {
                ranges.add(effectiveStart.toInt()..endCode.toInt())
            }
            cursor += 12
        }
        return ranges
    }

    private fun parseFormat4(bytes: ByteArray, offset: Int, limit: Int): List<IntRange> {
        if (offset + 14 > limit) return emptyList()
        val segCount = readU16(bytes, offset + 6) / 2
        val endCodeOffset = offset + 14
        val startCodeOffset = endCodeOffset + segCount * 2 + 2
        val idDeltaOffset = startCodeOffset + segCount * 2
        val idRangeOffsetBase = idDeltaOffset + segCount * 2
        if (idRangeOffsetBase + segCount * 2 > limit) return emptyList()

        val ranges = ArrayList<IntRange>(segCount)
        for (i in 0 until segCount) {
            val endCode = readU16(bytes, endCodeOffset + i * 2)
            val startCode = readU16(bytes, startCodeOffset + i * 2)
            if (startCode == 0xFFFF && endCode == 0xFFFF) continue
            if (startCode > endCode) continue

            val idDelta = readS16(bytes, idDeltaOffset + i * 2)
            val idRangeOffsetAddr = idRangeOffsetBase + i * 2
            val idRangeOffset = readU16(bytes, idRangeOffsetAddr)

            if (idRangeOffset == 0) {
                addDeltaMappedRanges(startCode, endCode, idDelta, ranges)
            } else {
                addLookupMappedRanges(bytes, limit, startCode, endCode, idDelta, idRangeOffsetAddr, idRangeOffset, ranges)
            }
        }
        return ranges
    }

    private fun addDeltaMappedRanges(
        startCode: Int,
        endCode: Int,
        idDelta: Int,
        out: MutableList<IntRange>
    ) {
        val zeroGlyphCode = (-idDelta) and 0xFFFF
        if (zeroGlyphCode in startCode..endCode) {
            if (startCode < zeroGlyphCode) out.add(startCode until zeroGlyphCode)
            if (zeroGlyphCode < endCode) out.add((zeroGlyphCode + 1)..endCode)
        } else {
            out.add(startCode..endCode)
        }
    }

    private fun addLookupMappedRanges(
        bytes: ByteArray,
        limit: Int,
        startCode: Int,
        endCode: Int,
        idDelta: Int,
        idRangeOffsetAddr: Int,
        idRangeOffset: Int,
        out: MutableList<IntRange>
    ) {
        var runStart = -1
        for (c in startCode..endCode) {
            val glyphAddr = idRangeOffsetAddr + idRangeOffset + 2 * (c - startCode)
            val rawGlyphId = if (glyphAddr in 0..(limit - 2)) readU16(bytes, glyphAddr) else 0
            val mappedGlyphId = if (rawGlyphId != 0) (rawGlyphId + idDelta) and 0xFFFF else 0
            if (mappedGlyphId != 0) {
                if (runStart == -1) runStart = c
            } else if (runStart != -1) {
                out.add(runStart until c)
                runStart = -1
            }
        }
        if (runStart != -1) {
            out.add(runStart..endCode)
        }
    }

    private fun readU16(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
    }

    private fun readS16(bytes: ByteArray, offset: Int): Int {
        return readU16(bytes, offset).toShort().toInt()
    }

    private fun readU32(bytes: ByteArray, offset: Int): Long {
        return ((bytes[offset].toLong() and 0xFF) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
            (bytes[offset + 3].toLong() and 0xFF)
    }

    private fun readI32(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
    }
}

object OpenTypeNameReader {
    private const val TAG_NAME = 0x6E616D65 // 'name'
    private const val SFNT_TRUETYPE_1 = 0x00010000
    private const val SFNT_OTTO = 0x4F54544F
    private const val SFNT_TRUE = 0x74727565
    private const val SFNT_TYP1 = 0x74797031

    fun isValidSfntHeader(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        val version = readI32(bytes, 0)
        return version == SFNT_TRUETYPE_1 ||
            version == SFNT_OTTO ||
            version == SFNT_TRUE ||
            version == SFNT_TYP1
    }

    /**
     * Reads only the SFNT header, table directory, and `'name'` table slice from [file]
     * so scanning large font files does not allocate or read the entire font binary into RAM.
     */
    fun readFamilyName(file: File): String? {
        return runCatching {
            val fileLen = file.length()
            if (fileLen < 12L) return null
            RandomAccessFile(file, "r").use { raf ->
                val header = ByteArray(12)
                raf.readFully(header)
                if (!isValidSfntHeader(header)) return null

                val numTables = readU16(header, 4)
                val dirSize = (numTables * 16).coerceAtMost((fileLen - 12L).toInt().coerceAtLeast(0))
                if (dirSize <= 0) return null
                val dirBytes = ByteArray(dirSize)
                raf.readFully(dirBytes)

                var nameOffset = -1L
                var nameLength = 0
                val tableEntries = dirSize / 16
                for (i in 0 until tableEntries) {
                    val rec = i * 16
                    if (readI32(dirBytes, rec) == TAG_NAME) {
                        nameOffset = readU32(dirBytes, rec + 8)
                        nameLength = readU32(dirBytes, rec + 12).toInt().coerceAtLeast(0)
                        break
                    }
                }
                if (nameOffset < 0L || nameOffset + 6L > fileLen) return null

                val readableLen = minOf(
                    maxOf(nameLength.toLong(), 6L),
                    fileLen - nameOffset,
                    1024L * 1024L
                ).toInt()
                if (readableLen < 6) return null

                val nameBytes = ByteArray(readableLen)
                raf.seek(nameOffset)
                raf.readFully(nameBytes)
                parseNameTable(nameBytes, baseOffset = 0, totalLimit = readableLen)
            }
        }.getOrNull()
    }

    fun readFamilyName(bytes: ByteArray): String? {
        if (!isValidSfntHeader(bytes)) return null
        val numTables = readU16(bytes, 4)
        var nameOffset = -1
        var nameLength = 0
        for (i in 0 until numTables) {
            val rec = 12 + i * 16
            if (rec + 16 > bytes.size) break
            if (readI32(bytes, rec) == TAG_NAME) {
                nameOffset = readU32(bytes, rec + 8).toInt()
                nameLength = readU32(bytes, rec + 12).toInt()
                break
            }
        }
        if (nameOffset < 0 || nameOffset + 6 > bytes.size) return null
        val tableEnd = minOf(bytes.size, nameOffset + maxOf(nameLength, 6))
        return parseNameTable(bytes, baseOffset = nameOffset, totalLimit = tableEnd)
    }

    private fun parseNameTable(bytes: ByteArray, baseOffset: Int, totalLimit: Int): String? {
        if (baseOffset + 6 > totalLimit) return null
        val count = readU16(bytes, baseOffset + 2)
        val stringOffset = readU16(bytes, baseOffset + 4)
        val storageStart = baseOffset + stringOffset
        if (storageStart < baseOffset || storageStart > totalLimit) return null

        var bestText: String? = null
        var bestScore = -1

        for (i in 0 until count) {
            val rec = baseOffset + 6 + i * 12
            if (rec + 12 > totalLimit) break
            val platformId = readU16(bytes, rec)
            val nameId = readU16(bytes, rec + 6)
            if (nameId != 1 && nameId != 16) continue
            val len = readU16(bytes, rec + 8)
            val off = readU16(bytes, rec + 10)
            val start = storageStart + off
            val end = start + len
            if (len <= 0 || start < storageStart || end > totalLimit) continue

            val decoded = runCatching {
                val charset = if (platformId == 0 || platformId == 3) Charsets.UTF_16BE else Charsets.ISO_8859_1
                String(bytes, start, len, charset)
            }.getOrNull()
                ?.replace("\r", " ")
                ?.replace("\n", " ")
                ?.replace(CONTROL_CHARS_REGEX, "")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: continue

            val nameIdScore = if (nameId == 16) 10 else 0
            val platformScore = when (platformId) {
                3 -> 3
                0 -> 2
                1 -> 1
                else -> 0
            }
            val totalScore = nameIdScore + platformScore
            if (totalScore > bestScore) {
                bestScore = totalScore
                bestText = decoded
            }
        }
        return bestText
    }

    private val CONTROL_CHARS_REGEX = Regex("[\\u0000-\\u001F]")

    private fun readU16(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
    }

    private fun readU32(bytes: ByteArray, offset: Int): Long {
        return ((bytes[offset].toLong() and 0xFF) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
            (bytes[offset + 3].toLong() and 0xFF)
    }

    private fun readI32(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
    }
}
