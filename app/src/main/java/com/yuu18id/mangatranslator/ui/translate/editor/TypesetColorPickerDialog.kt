package com.yuu18id.mangatranslator.ui.translate.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yuu18id.mangatranslator.R
import java.util.Locale

private val PRESET_COLOR_ROWS: List<List<Pair<Int, Int>>> = listOf(
    listOf(
        R.string.typeset_color_black to android.graphics.Color.BLACK,
        R.string.typeset_color_white to android.graphics.Color.WHITE,
        R.string.typeset_color_red to android.graphics.Color.rgb(229, 57, 53),
        R.string.typeset_color_crimson to android.graphics.Color.rgb(136, 14, 79),
        R.string.typeset_color_orange to android.graphics.Color.rgb(251, 140, 0),
        R.string.typeset_color_yellow to android.graphics.Color.rgb(253, 216, 53)
    ),
    listOf(
        R.string.typeset_color_green to android.graphics.Color.rgb(67, 160, 71),
        R.string.typeset_color_cyan to android.graphics.Color.rgb(0, 172, 193),
        R.string.typeset_color_blue to android.graphics.Color.rgb(30, 136, 229),
        R.string.typeset_color_navy to android.graphics.Color.rgb(13, 71, 161),
        R.string.typeset_color_purple to android.graphics.Color.rgb(142, 36, 170),
        R.string.typeset_color_magenta to android.graphics.Color.rgb(216, 27, 96)
    )
)


@Composable
fun TypesetColorPickerDialog(
    currentColor: Int?,
    target: ColorEditTarget = ColorEditTarget.TEXT,
    autoFallbackColor: Int? = null,
    showEyedropperButton: Boolean = true,
    onDismiss: () -> Unit,
    onStartEyedropper: () -> Unit,
    onColorSelected: (Int?) -> Unit
) {
    val isBackgroundTarget = target == ColorEditTarget.BACKGROUND
    val isOutlineTarget = target == ColorEditTarget.OUTLINE
    val defaultPreviewBase = when (target) {
        ColorEditTarget.BACKGROUND -> Color.White
        ColorEditTarget.OUTLINE -> autoFallbackColor?.let { Color(it) } ?: Color.White
        ColorEditTarget.TEXT -> Color.Black
    }
    val initialColor = if (currentColor != null) Color(currentColor) else defaultPreviewBase
    var red by remember { mutableFloatStateOf(initialColor.red * 255f) }
    var green by remember { mutableFloatStateOf(initialColor.green * 255f) }
    var blue by remember { mutableFloatStateOf(initialColor.blue * 255f) }
    var isDefault by remember { mutableStateOf(currentColor == null) }

    val currentPickedColor = Color(
        red = (red / 255f).coerceIn(0f, 1f),
        green = (green / 255f).coerceIn(0f, 1f),
        blue = (blue / 255f).coerceIn(0f, 1f)
    )

    val previewColor = if (isDefault) defaultPreviewBase else currentPickedColor
    val previewColorInt = previewColor.toArgb()

    fun hexString(c: Color): String {
        val r = (c.red * 255).toInt().coerceIn(0, 255)
        val g = (c.green * 255).toInt().coerceIn(0, 255)
        val b = (c.blue * 255).toInt().coerceIn(0, 255)
        return String.format(Locale.US, "#%02X%02X%02X", r, g, b)
    }

    var hexText by remember(currentPickedColor) { mutableStateOf(hexString(currentPickedColor)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (isBackgroundTarget) Icons.Default.FormatColorFill else Icons.Default.Palette,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(
                        when (target) {
                            ColorEditTarget.BACKGROUND -> R.string.typeset_bg_picker_title
                            ColorEditTarget.OUTLINE -> R.string.typeset_outline_picker_title
                            ColorEditTarget.TEXT -> R.string.typeset_color_picker_title
                        }
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Live Color Preview Swatch Card
                val lum = 0.299 * (previewColor.red * 255) + 0.587 * (previewColor.green * 255) + 0.114 * (previewColor.blue * 255)
                val strokeColor = if (lum > 140) Color.Black else Color.White

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp)
                    ) {
                        if (isBackgroundTarget && isDefault) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FormatColorReset,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .background(previewColor, CircleShape)
                                    .border(2.dp, strokeColor, CircleShape)
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column {
                            Text(
                                text = when {
                                    isDefault && isBackgroundTarget -> stringResource(R.string.typeset_bg_transparent)
                                    isDefault && isOutlineTarget -> stringResource(R.string.typeset_outline_color_auto)
                                    isDefault -> stringResource(R.string.typeset_color_auto)
                                    else -> hexString(previewColor)
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            if (!(isBackgroundTarget && isDefault)) {
                                Text(
                                    text = "RGB: (${(previewColor.red * 255).toInt()}, ${(previewColor.green * 255).toInt()}, ${(previewColor.blue * 255).toInt()})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // 2. Preset Quick Color Swatches
                Text(
                    text = stringResource(R.string.typeset_color_preset),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )

                // Default Reset Button
                OutlinedButton(
                    onClick = {
                        isDefault = true
                        red = defaultPreviewBase.red * 255f
                        green = defaultPreviewBase.green * 255f
                        blue = defaultPreviewBase.blue * 255f
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = if (isDefault) ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else ButtonDefaults.outlinedButtonColors()
                ) {
                    Icon(
                        imageVector = if (isBackgroundTarget) Icons.Default.FormatColorReset else Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(if (isBackgroundTarget) R.string.typeset_bg_transparent else R.string.typeset_color_reset_default))
                }

                // Grid of Preset Colors (2 rows of 6)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PRESET_COLOR_ROWS.forEach { rowColors ->
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            rowColors.forEach { (nameResId, colorInt) ->
                                val name = stringResource(nameResId)
                                val swatchColor = Color(colorInt)
                                val isSelected = !isDefault && previewColorInt == colorInt

                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .semantics { contentDescription = name }
                                        .background(swatchColor, CircleShape)
                                        .border(
                                            width = if (isSelected) 3.dp else 1.dp,
                                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                            shape = CircleShape
                                        )
                                        .clickable {
                                            isDefault = false
                                            red = swatchColor.red * 255f
                                            green = swatchColor.green * 255f
                                            blue = swatchColor.blue * 255f
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = if (colorInt == android.graphics.Color.WHITE || colorInt == android.graphics.Color.rgb(253, 216, 53)) Color.Black else Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (showEyedropperButton) {
                    HorizontalDivider()

                    // 3. Eyedropper from Image Button
                    FilledTonalButton(
                        onClick = onStartEyedropper,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.Colorize, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.typeset_color_pick_from_image),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                HorizontalDivider()

                // 4. Custom Color Sliders (RGB + Hex Input)
                Text(
                    text = stringResource(R.string.typeset_color_custom),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )

                // Red Slider
                Column {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Red (R)", style = MaterialTheme.typography.labelSmall, color = Color(0xFFE53935), fontWeight = FontWeight.Bold)
                        Text("${red.toInt()}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = red,
                        onValueChange = {
                            isDefault = false
                            red = it
                        },
                        valueRange = 0f..255f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFE53935),
                            activeTrackColor = Color(0xFFE53935)
                        )
                    )
                }

                // Green Slider
                Column {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Green (G)", style = MaterialTheme.typography.labelSmall, color = Color(0xFF43A047), fontWeight = FontWeight.Bold)
                        Text("${green.toInt()}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = green,
                        onValueChange = {
                            isDefault = false
                            green = it
                        },
                        valueRange = 0f..255f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF43A047),
                            activeTrackColor = Color(0xFF43A047)
                        )
                    )
                }

                // Blue Slider
                Column {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Blue (B)", style = MaterialTheme.typography.labelSmall, color = Color(0xFF1E88E5), fontWeight = FontWeight.Bold)
                        Text("${blue.toInt()}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = blue,
                        onValueChange = {
                            isDefault = false
                            blue = it
                        },
                        valueRange = 0f..255f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF1E88E5),
                            activeTrackColor = Color(0xFF1E88E5)
                        )
                    )
                }

                // Hex Input Field
                OutlinedTextField(
                    value = hexText,
                    onValueChange = { input ->
                        hexText = input
                        val cleaned = input.removePrefix("#").trim()
                        if (cleaned.length == 6) {
                            try {
                                val parsed = android.graphics.Color.parseColor("#$cleaned")
                                isDefault = false
                                red = (android.graphics.Color.red(parsed)).toFloat()
                                green = (android.graphics.Color.green(parsed)).toFloat()
                                blue = (android.graphics.Color.blue(parsed)).toFloat()
                            } catch (_: Exception) {}
                        }
                    },
                    label = { Text(stringResource(R.string.typeset_color_hex)) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isDefault) {
                        onColorSelected(null)
                    } else {
                        onColorSelected(previewColorInt)
                    }
                },
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(stringResource(R.string.action_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

