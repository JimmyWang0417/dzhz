package com.xjtu.toolbox.ui.components

import com.xjtu.toolbox.harmony.pickSystemPhotos

internal suspend fun pickImageBytes(): ByteArray? = pickSystemPhotos(1).singleOrNull()
