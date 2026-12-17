package com.xjtu.toolbox.community

internal val communityImages = CommunityByteImages { url -> communityClient?.picture(url) }
