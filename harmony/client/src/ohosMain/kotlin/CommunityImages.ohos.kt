package com.xjtu.toolbox.community

internal actual suspend fun communityPicture(url: String): ByteArray? = communityClient?.picture(url)

internal actual fun supportsCommunityPicture(url: String): Boolean = communityClient?.supportsPicture(url) != false
