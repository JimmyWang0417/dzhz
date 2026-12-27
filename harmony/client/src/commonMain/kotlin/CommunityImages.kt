package com.xjtu.toolbox.community

import io.github.dzhz.ui.platform.BitmapLruCache

internal val communityPictures = BitmapLruCache(12L * 1024 * 1024)
internal expect suspend fun communityPicture(url: String): ByteArray?
internal expect fun supportsCommunityPicture(url: String): Boolean
internal val communityImages = CommunityByteImages(communityPictures, ::communityPicture)
