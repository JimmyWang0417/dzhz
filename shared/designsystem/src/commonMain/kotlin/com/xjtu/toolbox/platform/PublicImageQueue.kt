package com.xjtu.toolbox.platform

import androidx.compose.ui.graphics.ImageBitmap

/** 社区缩略图与 Markdown 共用公开图片的并发请求，不能用于带身份的下载。 */
val publicImageLoads = PublicImageLoads<ImageBitmap>()
