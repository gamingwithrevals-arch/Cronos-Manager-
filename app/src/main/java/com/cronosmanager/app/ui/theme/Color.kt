package com.cronosmanager.app.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/*
 * Accent and surface colours follow the active theme (Cronos, Material You, Custom, and Light/Dark).
 * Because they are Compose state, every screen updates immediately when switched.
 */
var IsLightTheme by mutableStateOf(false)

var CronosBlue by mutableStateOf(Color(0xFF2F7CFF))
var CronosBlueDeep by mutableStateOf(Color(0xFF0B3D91))
var CronosCyan by mutableStateOf(Color(0xFF35D6FF))
var CronosBlueSoft by mutableStateOf(Color(0xFF8FC2FF))

var Ink by mutableStateOf(Color(0xFF02060D))
var InkBlue by mutableStateOf(Color(0xFF061529))
var NightBlue by mutableStateOf(Color(0xFF081A30))
var GlassWhite by mutableStateOf(Color(0xFFFFFFFF))
var TextPrimary by mutableStateOf(Color(0xFFF2F7FF))
var TextSecondary by mutableStateOf(Color(0xFFA9BEDB))

val Success = Color(0xFF4ADE80)
val Warning = Color(0xFFFFC857)
val Danger = Color(0xFFFF6B6B)

/** Solid panel colours for the Pure Material You theme. Set by the theme engine. */
var SolidSurface by mutableStateOf(Color(0xFF081A30))
var SolidSurfaceRim by mutableStateOf(Color(0x33FFFFFF))
