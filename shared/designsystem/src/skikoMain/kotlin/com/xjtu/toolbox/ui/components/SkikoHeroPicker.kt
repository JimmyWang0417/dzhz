package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.platform.rememberFileRequest
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.ui.l10n.CommonStrings

@Composable
actual fun rememberHeroImagePicker(onPicked: (ByteArray) -> Unit): () -> Unit =
    rememberFileRequest(::pickImageBytes, onPicked) { showFailure(it.message ?: CommonStrings.current.heroImageReadFailed) }

internal expect suspend fun pickImageBytes(): ByteArray?
