package com.yuu18id.mangatranslator.ui.translate.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yuu18id.mangatranslator.R
import java.util.Locale

@Composable
internal fun RenderEditorEyedropperPanel(
    eyedropperTarget: ColorEditTarget,
    eyedropperSampledColor: Int?,
    selectedBlock: EditableRenderBlock?,
    onCancel: () -> Unit,
    onApply: (Int) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        tonalElevation = 8.dp,
        shadowElevation = 12.dp,
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                    )
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                val sampleCol = eyedropperSampledColor ?: when (eyedropperTarget) {
                    ColorEditTarget.BACKGROUND -> selectedBlock?.customBgColor ?: android.graphics.Color.WHITE
                    ColorEditTarget.OUTLINE -> selectedBlock?.getEffectiveStrokeColor() ?: android.graphics.Color.WHITE
                    ColorEditTarget.TEXT -> selectedBlock?.getEffectiveTextColor() ?: android.graphics.Color.BLACK
                }
                val sampleColorObj = Color(sampleCol)
                val lum = 0.299 * (sampleColorObj.red * 255) +
                    0.587 * (sampleColorObj.green * 255) +
                    0.114 * (sampleColorObj.blue * 255)
                val strokeColor = if (lum > 140) Color.Black else Color.White

                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .background(sampleColorObj, CircleShape)
                        .border(2.dp, strokeColor, CircleShape)
                )

                Column(modifier = Modifier.weight(1f)) {
                    val hexStr = String.format(Locale.US, "#%06X", (0xFFFFFF and sampleCol))
                    Text(
                        text = hexStr,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.typeset_eyedropper_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
                Button(
                    enabled = eyedropperSampledColor != null,
                    onClick = {
                        eyedropperSampledColor?.let(onApply)
                    },
                    modifier = Modifier.weight(1.5f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.typeset_eyedropper_apply))
                }
            }
        }
    }
}
