package com.yuu18id.mangatranslator.ui.gallery

import android.app.Activity
import android.content.IntentSender
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.yuu18id.mangatranslator.data.storage.MediaExporter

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
        contract = ActivityResultContracts.RequestPermission()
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
                    readPermissionLauncher.launch(MediaExporter.requiredExportPermission())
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
