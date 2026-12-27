package com.cronosmanager.app.ui.screens

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.ui.components.cronosCardSurface
import com.cronosmanager.app.ui.theme.CronosBlue

fun Modifier.liquidGlass(radius: Dp = 22.dp, glow: Color = CronosBlue): Modifier =
    cronosCardSurface(shape = RoundedCornerShape(radius), glow = glow)
