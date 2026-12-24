package com.xjtu.toolbox.account

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap

/** 账号头像的照片那一格（缝）。 */
fun interface AccountPhotoSource {
    @Composable
    fun photo(accountId: String): ImageBitmap?
}
