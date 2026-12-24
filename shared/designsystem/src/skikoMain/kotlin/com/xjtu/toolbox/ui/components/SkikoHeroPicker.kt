package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.platform.rememberFileRequest
import com.xjtu.toolbox.platform.showBriefMessage

@Composable
actual fun rememberHeroImagePicker(onPicked: (ByteArray) -> Unit): () -> Unit =
    rememberFileRequest(::pickImageBytes, onPicked) { showBriefMessage(it.message ?: "无法读取所选图片") }

internal expect suspend fun pickImageBytes(): ByteArray?
