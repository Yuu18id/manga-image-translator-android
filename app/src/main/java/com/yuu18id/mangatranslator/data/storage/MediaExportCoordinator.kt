package com.yuu18id.mangatranslator.data.storage

import android.content.IntentSender
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Shared UI-facing export events emitted by Gallery and Reader export coordinators. */
sealed interface MediaExportEvent {
    data class Success(val count: Int) : MediaExportEvent
    data class NeedsWriteConsent(val intentSender: IntentSender) : MediaExportEvent
    data object ConsentDenied : MediaExportEvent
    data object ReadPermissionRequired : MediaExportEvent
    data object OverwriteBlockedByProtectedFile : MediaExportEvent
    data class Error(val message: String) : MediaExportEvent
}

/**
 * Coordinates asynchronous gallery/reader media exports, active-key deduplication,
 * and Android 10+ write-consent retries across ViewModels without duplicating outcome handling.
 */
class MediaExportCoordinator<Key>(
    private val mediaExporter: MediaExportGateway,
    private val scope: CoroutineScope
) {
    private data class PendingExport<Key>(
        val keys: Set<Key>,
        val requests: List<ExportImageRequest>
    )

    private val _exportEvents = MutableSharedFlow<MediaExportEvent>()
    val exportEvents: SharedFlow<MediaExportEvent> = _exportEvents.asSharedFlow()

    private val _exportingKeys = MutableStateFlow<Set<Key>>(emptySet())
    val exportingKeys: StateFlow<Set<Key>> = _exportingKeys.asStateFlow()

    private var pendingConsentExport: PendingExport<Key>? = null

    fun startExport(keys: Set<Key>, requests: List<ExportImageRequest>) {
        if (keys.isEmpty() || requests.isEmpty()) return
        if (_exportingKeys.value.any { it in keys }) return
        _exportingKeys.value = _exportingKeys.value + keys

        scope.launch {
            try {
                when (val outcome = mediaExporter.exportRequests(requests)) {
                    is MediaExportOutcome.Success -> {
                        pendingConsentExport = null
                        _exportEvents.emit(MediaExportEvent.Success(outcome.exportedCount))
                    }
                    is MediaExportOutcome.NeedsConsent -> {
                        pendingConsentExport = PendingExport(keys, requests)
                        _exportEvents.emit(MediaExportEvent.NeedsWriteConsent(outcome.intentSender))
                    }
                    MediaExportOutcome.ReadPermissionRequired -> {
                        pendingConsentExport = null
                        _exportEvents.emit(MediaExportEvent.ReadPermissionRequired)
                    }
                    MediaExportOutcome.OverwriteBlockedByProtectedFile -> {
                        pendingConsentExport = null
                        _exportEvents.emit(MediaExportEvent.OverwriteBlockedByProtectedFile)
                    }
                    is MediaExportOutcome.Failure -> {
                        pendingConsentExport = null
                        _exportEvents.emit(MediaExportEvent.Error(outcome.message))
                    }
                }
            } catch (e: CancellationException) {
                pendingConsentExport = null
                throw e
            } finally {
                _exportingKeys.value = _exportingKeys.value - keys
            }
        }
    }

    fun onWriteConsentResult(granted: Boolean) {
        val pending = pendingConsentExport ?: return
        pendingConsentExport = null
        if (!granted) {
            scope.launch {
                _exportEvents.emit(MediaExportEvent.ConsentDenied)
            }
            return
        }
        startExport(pending.keys, pending.requests)
    }
}
