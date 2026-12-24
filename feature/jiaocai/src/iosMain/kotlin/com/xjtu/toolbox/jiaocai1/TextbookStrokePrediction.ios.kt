package com.xjtu.toolbox.jiaocai1

import androidx.compose.runtime.Composable
import androidx.compose.ui.input.pointer.PointerEvent

// 使用已采样的笔迹，并由共享逻辑判断手势是否取消。
@Composable
internal actual fun rememberTextbookStrokePredictor(): TextbookStrokePredictor? = null

internal actual fun PointerEvent.platformStrokeCancelled(): Boolean? = null
