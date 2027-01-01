package com.xjtu.toolbox.ui.components

import com.xjtu.toolbox.harmony.pickSystemPhotos

internal actual suspend fun pickImageBytes(): ByteArray? = pickSystemPhotos(1).singleOrNull()
