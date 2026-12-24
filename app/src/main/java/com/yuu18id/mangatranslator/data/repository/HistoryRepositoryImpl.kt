package com.yuu18id.mangatranslator.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.yuu18id.mangatranslator.data.local.TranslationHistoryDao
import com.yuu18id.mangatranslator.data.local.TranslationHistoryEntity
import com.yuu18id.mangatranslator.data.local.model.TextBlockDto
import com.yuu18id.mangatranslator.data.storage.BitmapStorage
import com.yuu18id.mangatranslator.data.textline.LanguageDetector
import com.yuu18id.mangatranslator.domain.model.Language
import com.yuu18id.mangatranslator.domain.model.TextBlock
import com.yuu18id.mangatranslator.domain.model.TranslationHistoryItem
import com.yuu18id.mangatranslator.domain.model.TranslationResult
import com.yuu18id.mangatranslator.domain.model.TranslatorType
import com.yuu18id.mangatranslator.domain.repository.FullHistoryRecord
import com.yuu18id.mangatranslator.domain.repository.HistoryRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import javax.inject.Inject

class HistoryRepositoryImpl @Inject constructor(
    private val historyDao: TranslationHistoryDao,
    @ApplicationContext private val context: Context
) : HistoryRepository {

    companion object {
        private const val SQLITE_BIND_CHUNK_SIZE = 900
        internal const val HISTORY_SOURCE_LANG_AUTO = "AUTO"
        private val languageDetector = LanguageDetector()

        internal fun parseStoredHistorySourceLang(rawValue: String?): Language? {
            if (rawValue.isNullOrBlank() || rawValue == HISTORY_SOURCE_LANG_AUTO) return null
            return runCatching { Language.valueOf(rawValue) }.getOrNull()
        }

        internal fun resolveHistorySourceLangForSave(
            configuredOrDetected: Language?,
            textBlocks: List<TextBlock>,
            detector: LanguageDetector = languageDetector
        ): String {
            val resolved = configuredOrDetected ?: detector.detectSourceLanguage(textBlocks.map { it.text })
            return resolved?.name ?: HISTORY_SOURCE_LANG_AUTO
        }

        internal fun buildHistoryFileKey(timestamp: Long): String {
            return "${timestamp}_${UUID.randomUUID().toString().take(8)}"
        }

        internal fun buildHistoryImageFileName(prefix: String, fileKey: String): String {
            return "${prefix}_${fileKey}.png"
        }
    }

    private val historyDir: File by lazy {
        File(context.filesDir, "history").apply { if (!exists()) mkdirs() }
    }
    private val json = Json { ignoreUnknownKeys = true }

    override fun getAllTranslations(): Flow<List<TranslationHistoryItem>> {
        return historyDao.getAllUnbounded().map { entities ->
            entities.map { entity -> entity.toDomain() }
        }
    }

    override fun getRecentTranslations(limit: Int): Flow<List<TranslationHistoryItem>> {
        return historyDao.getAll(limit).map { entities ->
            entities.map { entity -> entity.toDomain() }
        }
    }

    override suspend fun getTranslationById(id: Long): TranslationHistoryItem? = withContext(Dispatchers.IO) {
        historyDao.getById(id)?.toDomain()
    }

    override suspend fun getTranslationsByIds(ids: List<Long>): List<TranslationHistoryItem> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext emptyList()
        val entities = ids.distinct().chunked(SQLITE_BIND_CHUNK_SIZE).flatMap { historyDao.getByIds(it) }
        // Preserve the original order from ids
        val entityMap = entities.associateBy { it.id }
        ids.mapNotNull { id -> entityMap[id]?.toDomain() }
    }

    override fun observeTranslationsByIds(ids: List<Long>): Flow<List<TranslationHistoryItem>> {
        if (ids.isEmpty()) return flowOf(emptyList())
        val chunks = ids.distinct().chunked(SQLITE_BIND_CHUNK_SIZE)
        val chunkFlows = chunks.map { chunk -> historyDao.observeByIds(chunk) }
        val combinedFlow = if (chunkFlows.size == 1) {
            chunkFlows.first()
        } else {
            combine(chunkFlows) { lists -> lists.flatMap { it } }
        }
        return combinedFlow.map { entities ->
            val entityMap = entities.associateBy { it.id }
            ids.mapNotNull { id -> entityMap[id]?.toDomain() }
        }
    }

    override suspend fun getFullHistoryRecord(id: Long, includeTranslatedBitmap: Boolean): FullHistoryRecord? = withContext(Dispatchers.IO) {
        val entity = historyDao.getById(id) ?: return@withContext null
        val item = entity.toDomain()

        coroutineScope {
            val origDeferred = async {
                if (entity.thumbnailPath.isNotBlank() && File(entity.thumbnailPath).exists()) {
                    BitmapFactory.decodeFile(entity.thumbnailPath)
                } else null
            }

            val transDeferred = async {
                if (includeTranslatedBitmap && entity.resultPath.isNotBlank() && File(entity.resultPath).exists()) {
                    BitmapFactory.decodeFile(entity.resultPath)
                } else null
            }

            val inpaintDeferred = async {
                if (!entity.inpaintedPath.isNullOrBlank() && File(entity.inpaintedPath).exists()) {
                    BitmapFactory.decodeFile(entity.inpaintedPath)
                } else null
            }

            val blocksDeferred = async {
                if (!entity.blocksJsonPath.isNullOrBlank() && File(entity.blocksJsonPath).exists()) {
                    try {
                        val jsonStr = File(entity.blocksJsonPath).readText()
                        val dtos = json.decodeFromString<List<TextBlockDto>>(jsonStr)
                        dtos.map { it.toDomain() }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        emptyList()
                    }
                } else emptyList()
            }

            val origBitmap = origDeferred.await()
            val transBitmap = transDeferred.await()
            val inpaintBitmap = inpaintDeferred.await() ?: origBitmap
            val textBlocks = blocksDeferred.await()

            FullHistoryRecord(
                item = item,
                originalBitmap = origBitmap,
                translatedBitmap = transBitmap,
                inpaintedBitmap = inpaintBitmap,
                textBlocks = textBlocks
            )
        }
    }

    override suspend fun saveTranslation(
        result: TranslationResult,
        batchId: String?,
        batchName: String?,
        pageIndex: Int
    ): Long = withContext(Dispatchers.IO) {
        val timestamp = if (result.timestamp > 0) result.timestamp else System.currentTimeMillis()
        val fileKey = buildHistoryFileKey(timestamp)

        val origFile = File(historyDir, buildHistoryImageFileName("orig", fileKey))
        val transFile = File(historyDir, buildHistoryImageFileName("trans", fileKey))
        var inpaintFile: File? = null
        var blocksFile: File? = null

        try {
            val (inpaintPath, blocksPath) = coroutineScope {
                val origDeferred = async { saveBitmap(result.originalImage, origFile) }
                val transDeferred = async { saveBitmap(result.translatedImage, transFile) }

                val inpaintDeferred = result.inpaintedImage?.let { inpaintBmp ->
                    val target = File(historyDir, buildHistoryImageFileName("inpaint", fileKey))
                    inpaintFile = target
                    async {
                        saveBitmap(inpaintBmp, target)
                        target.absolutePath
                    }
                }

                val blocksDeferred = if (result.textBlocks.isNotEmpty()) {
                    val target = File(historyDir, "blocks_${fileKey}.json")
                    blocksFile = target
                    async {
                        val dtos = result.textBlocks.map { block -> TextBlockDto.fromDomain(block) }
                        target.writeText(json.encodeToString(dtos))
                        target.absolutePath
                    }
                } else null

                origDeferred.await()
                transDeferred.await()
                Pair(inpaintDeferred?.await(), blocksDeferred?.await())
            }

            val entity = TranslationHistoryEntity(
                thumbnailPath = origFile.absolutePath,
                resultPath = transFile.absolutePath,
                sourceLang = resolveHistorySourceLangForSave(result.config.translator.sourceLang, result.textBlocks),
                targetLang = result.config.translator.targetLang.name,
                translatorType = result.config.translator.translatorType.name,
                textBlockCount = result.textBlocks.size,
                timestamp = timestamp,
                processingTimeMs = result.processingTimeMs,
                inpaintedPath = inpaintPath,
                blocksJsonPath = blocksPath,
                batchId = batchId,
                batchName = batchName,
                pageIndex = pageIndex
            )
            historyDao.insertOne(entity)
        } catch (t: Throwable) {
            runCatching { origFile.delete() }
            runCatching { transFile.delete() }
            inpaintFile?.let { f -> runCatching { f.delete() } }
            blocksFile?.let { f -> runCatching { f.delete() } }
            throw t
        }
    }

    override suspend fun updateTranslation(
        id: Long,
        result: TranslationResult,
        replaceInpaintedImage: Boolean
    ): Long = withContext(Dispatchers.IO) {
        val existing = historyDao.getById(id)
            ?: return@withContext saveTranslation(result)

        val timestamp = if (result.timestamp > 0) result.timestamp else System.currentTimeMillis()
        val fileKey = buildHistoryFileKey(timestamp)

        val newTransFile = File(historyDir, buildHistoryImageFileName("trans", fileKey))
        var newInpaintFile: File? = null
        var newBlocksFile: File? = null

        try {
            // 1. Write new files BEFORE touching existing files so failed writes never lose history
            val shouldWriteInpaint = result.inpaintedImage != null && (
                replaceInpaintedImage ||
                    existing.inpaintedPath.isNullOrBlank() ||
                    !File(existing.inpaintedPath).exists()
                )
            val (inpaintPath, blocksPath) = coroutineScope {
                val transDeferred = async { saveBitmap(result.translatedImage, newTransFile) }

                val inpaintDeferred = if (shouldWriteInpaint) {
                    val target = File(historyDir, buildHistoryImageFileName("inpaint", fileKey))
                    newInpaintFile = target
                    async {
                        saveBitmap(result.inpaintedImage!!, target)
                        target.absolutePath
                    }
                } else null

                val blocksDeferred = if (result.textBlocks.isNotEmpty()) {
                    val target = File(historyDir, "blocks_${fileKey}.json")
                    newBlocksFile = target
                    async {
                        val dtos = result.textBlocks.map { block -> TextBlockDto.fromDomain(block) }
                        target.writeText(json.encodeToString(dtos))
                        target.absolutePath
                    }
                } else null

                transDeferred.await()
                val resolvedInpaintPath = inpaintDeferred?.await() ?: existing.inpaintedPath
                Pair(resolvedInpaintPath, blocksDeferred?.await())
            }

            // 2. Commit DB row pointing to the newly persisted files
            val resolvedSourceLang = result.config.translator.sourceLang
                ?: languageDetector.detectSourceLanguage(result.textBlocks.map { it.text })
            val updatedEntity = existing.copy(
                resultPath = newTransFile.absolutePath,
                sourceLang = resolvedSourceLang?.name ?: existing.sourceLang,
                targetLang = result.config.translator.targetLang.name,
                translatorType = result.config.translator.translatorType.name,
                textBlockCount = result.textBlocks.size,
                timestamp = timestamp,
                inpaintedPath = inpaintPath,
                blocksJsonPath = blocksPath
            )
            historyDao.updateOne(updatedEntity)

            // 3. Delete superseded files only after DB commit succeeds
            if (existing.resultPath.isNotBlank() && existing.resultPath != newTransFile.absolutePath) {
                runCatching { File(existing.resultPath).delete() }
            }
            if (!existing.inpaintedPath.isNullOrBlank() && existing.inpaintedPath != inpaintPath) {
                runCatching { File(existing.inpaintedPath).delete() }
            }
            if (!existing.blocksJsonPath.isNullOrBlank() && existing.blocksJsonPath != blocksPath) {
                runCatching { File(existing.blocksJsonPath).delete() }
            }
            id
        } catch (t: Throwable) {
            runCatching { newTransFile.delete() }
            newInpaintFile?.let { f -> runCatching { f.delete() } }
            newBlocksFile?.let { f -> runCatching { f.delete() } }
            throw t
        }
    }

    override suspend fun getDistinctBatchNames(): List<String> = withContext(Dispatchers.IO) {
        historyDao.getDistinctBatchNames()
    }

    override suspend fun updateBatchName(batchId: String, newName: String) = withContext(Dispatchers.IO) {
        historyDao.updateBatchName(batchId, newName)
    }

    override suspend fun updateBatchNameByIds(ids: List<Long>, newName: String) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        ids.distinct().chunked(SQLITE_BIND_CHUNK_SIZE).forEach { chunk ->
            historyDao.updateBatchNameByIds(chunk, newName)
        }
    }

    override suspend fun deleteTranslation(id: Long) = withContext(Dispatchers.IO) {
        val entity = historyDao.getById(id)
        if (entity != null) {
            historyDao.deleteOne(id)
            deleteEntityFiles(entity)
        }
    }

    override suspend fun deleteTranslations(ids: Collection<Long>) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        ids.distinct().chunked(SQLITE_BIND_CHUNK_SIZE).forEach { chunk ->
            val entities = historyDao.getByIds(chunk)
            historyDao.deleteByIds(chunk)
            entities.forEach(::deleteEntityFiles)
        }
    }

    private fun deleteEntityFiles(entity: TranslationHistoryEntity) {
        runCatching { File(entity.thumbnailPath).delete() }
        runCatching { File(entity.resultPath).delete() }
        entity.inpaintedPath?.let { runCatching { File(it).delete() } }
        entity.blocksJsonPath?.let { runCatching { File(it).delete() } }
    }

    override suspend fun clearHistory(): Unit = withContext(Dispatchers.IO) {
        historyDao.clearAll()
        runCatching {
            historyDir.listFiles()?.forEach { it.delete() }
        }
    }

    private fun saveBitmap(bitmap: Bitmap, file: File) {
        try {
            BitmapStorage.saveToPng(bitmap, file)
        } catch (e: Exception) {
            android.util.Log.e("MangaTranslator", "Failed to save history bitmap: ${e.message}", e)
            throw e
        }
    }

    private fun TranslationHistoryEntity.toDomain() = TranslationHistoryItem(
        id = id,
        thumbnailPath = thumbnailPath,
        resultPath = resultPath,
        sourceLang = parseStoredHistorySourceLang(sourceLang),
        targetLang = runCatching { Language.valueOf(targetLang) }.getOrDefault(Language.ENG),
        translatorType = runCatching { TranslatorType.valueOf(translatorType) }.getOrDefault(TranslatorType.NONE),
        textBlockCount = textBlockCount,
        timestamp = timestamp,
        processingTimeMs = processingTimeMs,
        inpaintedPath = inpaintedPath,
        blocksJsonPath = blocksJsonPath,
        batchId = batchId,
        batchName = batchName,
        pageIndex = pageIndex
    )
}
