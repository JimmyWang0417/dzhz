package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

@Composable
internal actual fun StaticMeshBackground(modifier: Modifier, vertexColors: List<List<Color>>) =
    LinearMeshBackground(modifier, vertexColors)
