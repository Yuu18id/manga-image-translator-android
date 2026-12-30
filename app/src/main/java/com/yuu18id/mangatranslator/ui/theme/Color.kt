package com.yuu18id.mangatranslator.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

// "Ink, Paper & Cobalt Blue" Light Theme (60% Neutral Paper, 30% Graphite Ink, 10% Icon Blue #1A73E8)
val LightPrimary = Color(0xFF1A73E8)
val LightOnPrimary = Color(0xFFFFFFFF)
val LightPrimaryContainer = Color(0xFFE8F0FE)
val LightOnPrimaryContainer = Color(0xFF0D47A1)
val LightSecondary = Color(0xFF3D4451)
val LightOnSecondary = Color(0xFFFFFFFF)
val LightSecondaryContainer = Color(0xFFEBEEF2)
val LightOnSecondaryContainer = Color(0xFF1C2026)
val LightTertiary = Color(0xFFB33A2E)
val LightOnTertiary = Color(0xFFFFFFFF)
val LightTertiaryContainer = Color(0xFFFFDAD5)
val LightOnTertiaryContainer = Color(0xFF410002)
val LightError = Color(0xFFD93025)
val LightOnError = Color(0xFFFFFFFF)
val LightErrorContainer = Color(0xFFFCE8E6)
val LightOnErrorContainer = Color(0xFF5F1410)
val LightBackground = Color(0xFFF7F8FA)
val LightOnBackground = Color(0xFF181A1F)
val LightSurface = Color(0xFFF7F8FA)
val LightOnSurface = Color(0xFF181A1F)
val LightSurfaceVariant = Color(0xFFE8EBF0)
val LightOnSurfaceVariant = Color(0xFF5A606D)
val LightOutline = Color(0xFF7B818E)
val LightOutlineVariant = Color(0xFFDCE0E8)
val LightSurfaceContainerLowest = Color(0xFFFFFFFF)
val LightSurfaceContainerLow = Color(0xFFFFFFFF)
val LightSurfaceContainer = Color(0xFFF1F3F6)
val LightSurfaceContainerHigh = Color(0xFFEBEEF2)
val LightSurfaceContainerHighest = Color(0xFFE3E7ED)

// "Ink, Paper & Cobalt Blue" Dark Theme (Neutral Charcoal + Google Blue 300 #8AB4F8)
val DarkPrimary = Color(0xFF8AB4F8)
val DarkOnPrimary = Color(0xFF002A63)
val DarkPrimaryContainer = Color(0xFF173A6B)
val DarkOnPrimaryContainer = Color(0xFFD2E3FC)
val DarkSecondary = Color(0xFFB4BCC8)
val DarkOnSecondary = Color(0xFF1F242C)
val DarkSecondaryContainer = Color(0xFF2B303A)
val DarkOnSecondaryContainer = Color(0xFFE6E8EC)
val DarkTertiary = Color(0xFFFFB4A8)
val DarkOnTertiary = Color(0xFF690005)
val DarkTertiaryContainer = Color(0xFF93271D)
val DarkOnTertiaryContainer = Color(0xFFFFDAD5)
val DarkError = Color(0xFFF28B82)
val DarkOnError = Color(0xFF601410)
val DarkErrorContainer = Color(0xFF5C1A16)
val DarkOnErrorContainer = Color(0xFFFCE8E6)
val DarkBackground = Color(0xFF111317)
val DarkOnBackground = Color(0xFFE6E8EC)
val DarkSurface = Color(0xFF111317)
val DarkOnSurface = Color(0xFFE6E8EC)
val DarkSurfaceVariant = Color(0xFF242830)
val DarkOnSurfaceVariant = Color(0xFFA0A6B2)
val DarkOutline = Color(0xFF7B818E)
val DarkOutlineVariant = Color(0xFF323742)
val DarkSurfaceContainerLowest = Color(0xFF0D0F12)
val DarkSurfaceContainerLow = Color(0xFF191C22)
val DarkSurfaceContainer = Color(0xFF1E2229)
val DarkSurfaceContainerHigh = Color(0xFF272C35)
val DarkSurfaceContainerHighest = Color(0xFF313742)

// Semantic status and editor chrome colors
val StatusSuccessGreen = Color(0xFF1E8E3E)
val StatusSuccessContainerLight = Color(0xFFE6F4EA)
val StatusSuccessContainerDark = Color(0xFF163522)
val StatusWarningAmber = Color(0xFFD97706)
val StatusWarningContainerLight = Color(0xFFFEF7E0)
val StatusWarningContainerDark = Color(0xFF36280E)

@Composable
fun statusWarningContainerColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
        StatusWarningContainerDark
    } else {
        StatusWarningContainerLight
    }

@Composable
fun statusSuccessContainerColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
        StatusSuccessContainerDark
    } else {
        StatusSuccessContainerLight
    }

val EditorCanvasBackground = Color(0xFF141519)
val EditorHandleOrange = Color(0xFFFF9800)
val EditorHandleIdleCyan = Color(0xFF00E5FF)
val EditorHandleActiveOrange = Color(0xFFFF6D00)
val EditorHandleRotateAmber = Color(0xFFFFAB00)
val EditorHandleGlyphDarkOrange = Color(0xFFE65100)
val EditorNewBoxGreen = Color(0xFF4CAF50)
