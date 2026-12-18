package com.xjtu.toolbox.community

import com.xjtu.toolbox.platform.BitmapLruCache

internal val communityPictures = BitmapLruCache(12L * 1024 * 1024)
internal suspend fun communityPicture(url: String) = communityClient?.picture(url)
internal val communityImages = CommunityByteImages(communityPictures, ::communityPicture)
