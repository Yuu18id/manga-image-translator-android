package com.yuu18id.mangatranslator.ui.gallery

import android.app.Activity
import android.content.IntentSender
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.yuu18id.mangatranslator.R
import com.yuu18id.mangatranslator.data.storage.MediaExportEvent
import com.yuu18id.mangatranslator.data.storage.MediaExporter
import kotlinx.coroutines.flow.Flow

internal class MediaExportLaunchers(
    val runWithReadPermission: (action: () -> Unit) -> Unit,
    val launchWriteConsent: (IntentSender) -> Unit
)

@Composable
internal fun rememberMediaExportLaunchers(
    onWriteConsentResult: (Boolean) -> Unit
): MediaExportLaunchers {
    val context = LocalContext.current
    val currentOnConsentResult by rememberUpdatedState(onWriteConsentResult)
    var pendingPermissionAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val readPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        val action = pendingPermissionAction
        pendingPermissionAction = null
        action?.invoke()
    }

    val writeConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        currentOnConsentResult(result.resultCode == Activity.RESULT_OK)
    }

    return remember(context, readPermissionLauncher, writeConsentLauncher) {
        MediaExportLaunchers(
            runWithReadPermission = { action ->
                if (!MediaExporter.hasReadPermissionForExport(context)) {
                    pendingPermissionAction = action
                    readPermissionLauncher.launch(MediaExporter.requiredExportPermissions())
                } else {
                    action()
                }
            },
            launchWriteConsent = { intentSender ->
                writeConsentLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
            }
        )
    }
}

@Composable
internal fun CollectMediaExportEvents(
    exportEvents: Flow<MediaExportEvent>,
    exportLaunchers: MediaExportLaunchers,
    snackbarHostState: SnackbarHostState
) {
    val context = LocalContext.current
    LaunchedEffect(exportEvents) {
        exportEvents.collect { event ->
            when (event) {
                is MediaExportEvent.Success -> {
                    val msg = if (event.count == 1) {
                        context.getString(R.string.gallery_save_success_single)
                    } else {
                        context.resources.getQuantityString(R.plurals.gallery_save_success_multiple, event.count, event.count)
                    }
                    snackbarHostState.showSnackbar(msg)
                }
                is MediaExportEvent.NeedsWriteConsent -> {
                    exportLaunchers.launchWriteConsent(event.intentSender)
                }
                MediaExportEvent.ConsentDenied -> {
                    snackbarHostState.showSnackbar(context.getString(R.string.gallery_save_replace_denied))
                }
                MediaExportEvent.ReadPermissionRequired -> {
                    snackbarHostState.showSnackbar(context.getString(R.string.gallery_save_read_permission_required))
                }
                MediaExportEvent.OverwriteBlockedByProtectedFile -> {
                    snackbarHostState.showSnackbar(context.getString(R.string.gallery_save_protected_overwrite_blocked))
                }
                is MediaExportEvent.Error -> {
                    snackbarHostState.showSnackbar(event.message)
                }
            }
        }
    }
}
