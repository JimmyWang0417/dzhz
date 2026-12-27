package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable

/** 选一张本地图片，回调原始字节（在主线程调用）。返回触发选择器的动作。 */
@Composable
expect fun rememberHeroImagePicker(onPicked: (ByteArray) -> Unit): () -> Unit
