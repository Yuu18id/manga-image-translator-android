package com.yuu18id.mangatranslator

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yuu18id.mangatranslator.domain.model.AppThemeMode
import com.yuu18id.mangatranslator.domain.repository.SettingsRepository
import com.yuu18id.mangatranslator.service.BatchTranslationManager
import com.yuu18id.mangatranslator.service.BatchTranslationService
import com.yuu18id.mangatranslator.ui.navigation.AppNavigation
import com.yuu18id.mangatranslator.ui.reader.ReaderViewModel
import com.yuu18id.mangatranslator.ui.theme.MangaTranslatorTheme
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var batchTranslationManager: Lazy<BatchTranslationManager>

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private val sharedImageRequestState = mutableStateOf<Pair<Uri, Long>?>(null)
    private var nextShareToken = 0L
    private val batchShareTokenState = mutableStateOf(0L)
    private var nextBatchShareToken = 0L
    private val readerDeepLinkState = mutableStateOf<Pair<List<Long>, Long>?>(null)
    private var nextReaderDeepLinkToken = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        handleIntent(intent)

        setContent {
            val themeMode by settingsRepository.getAppThemeMode()
                .collectAsStateWithLifecycle(initialValue = AppThemeMode.SYSTEM)
            MangaTranslatorTheme(themeMode = themeMode) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val shareReq = sharedImageRequestState.value
                    val readerReq = readerDeepLinkState.value
                    AppNavigation(
                        initialImageUri = shareReq?.first,
                        initialShareToken = shareReq?.second ?: 0L,
                        initialBatchShareToken = batchShareTokenState.value,
                        initialReaderIds = readerReq?.first ?: emptyList(),
                        initialReaderToken = readerReq?.second ?: 0L
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == BatchTranslationService.ACTION_OPEN_BATCH_READER) {
            val rawIds = intent.getStringExtra(BatchTranslationService.EXTRA_READER_HISTORY_IDS)
            intent.removeExtra(BatchTranslationService.EXTRA_READER_HISTORY_IDS)
            intent.action = null
            val ids = ReaderViewModel.parseHistoryIdsArg(rawIds)
            if (ids.isNotEmpty()) {
                val manager = batchTranslationManager.get()
                manager.markCompletedSessionClosing()
                manager.consumePendingCompletedReset()
                readerDeepLinkState.value = ids to (++nextReaderDeepLinkToken)
            }
            return
        }
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("image/") == true) {
            val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            intent.removeExtra(Intent.EXTRA_STREAM)
            intent.action = null
            if (uri == null) return
            val protectedDirs = listOfNotNull(filesDir, cacheDir, dataDir)
            if (isSafeExternalShareUri(uri, protectedDirs)) {
                sharedImageRequestState.value = uri to (++nextShareToken)
            }
            return
        }
        if (intent.action == Intent.ACTION_SEND_MULTIPLE && intent.type?.startsWith("image/") == true) {
            val uris = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?: emptyList()
            intent.removeExtra(Intent.EXTRA_STREAM)
            intent.action = null
            val protectedDirs = listOfNotNull(filesDir, cacheDir, dataDir)
            val safeUris = uris.filter { isSafeExternalShareUri(it, protectedDirs) }
            if (safeUris.size == 1) {
                sharedImageRequestState.value = safeUris.first() to (++nextShareToken)
            } else if (safeUris.size > 1) {
                batchTranslationManager.get().addImages(safeUris)
                batchShareTokenState.value = ++nextBatchShareToken
            }
        }
    }

    companion object {
        internal fun isSafeExternalShareUri(uri: Uri, appProtectedDirs: List<File>): Boolean {
            return isSafeExternalShareTarget(uri.scheme, uri.path, appProtectedDirs)
        }

        internal fun isSafeExternalShareTarget(
            scheme: String?,
            rawPath: String?,
            appProtectedDirs: List<File>
        ): Boolean {
            val cleanScheme = scheme?.lowercase() ?: return false
            if (cleanScheme == "content") return true
            if (cleanScheme != "file") return false

            val path = rawPath ?: return false
            val canonicalPath = runCatching { File(path).canonicalPath }.getOrNull() ?: return false
            return appProtectedDirs.none { dir ->
                val protectedPath = runCatching { dir.canonicalPath }.getOrNull() ?: return@none false
                canonicalPath == protectedPath || canonicalPath.startsWith(protectedPath + File.separator)
            }
        }
    }
}
