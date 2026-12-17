package com.xjtu.toolbox.jiaocai1

import androidx.compose.runtime.Composable
import androidx.compose.ui.input.pointer.PointerEvent

@Composable
internal actual fun rememberTextbookStrokePredictor(): TextbookStrokePredictor? = null

internal actual fun PointerEvent.platformStrokeCancelled(): Boolean? = null
