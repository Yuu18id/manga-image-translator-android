package com.yuu18id.mangatranslator

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.yuu18id.mangatranslator.service.BatchTranslationManager
import com.yuu18id.mangatranslator.service.BatchTranslationService
import com.yuu18id.mangatranslator.ui.navigation.AppNavigation
import com.yuu18id.mangatranslator.ui.reader.ReaderViewModel
import com.yuu18id.mangatranslator.ui.theme.MangaTranslatorTheme
import androidx.compose.runtime.mutableStateOf
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var batchTranslationManager: Lazy<BatchTranslationManager>

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Result handled */ }

    private val sharedImageRequestState = mutableStateOf<Pair<Uri, Long>?>(null)
    private var nextShareToken = 0L
    private val readerDeepLinkState = mutableStateOf<Pair<List<Long>, Long>?>(null)
    private var nextReaderDeepLinkToken = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        requestNotificationPermissionIfNeeded()
        handleIntent(intent)

        setContent {
            MangaTranslatorTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val shareReq = sharedImageRequestState.value
                    val readerReq = readerDeepLinkState.value
                    AppNavigation(
                        initialImageUri = shareReq?.first,
                        initialShareToken = shareReq?.second ?: 0L,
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

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
