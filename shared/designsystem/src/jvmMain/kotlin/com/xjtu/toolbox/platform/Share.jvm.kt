package com.xjtu.toolbox.platform

internal actual suspend fun shareSkikoLink(title: String, url: String): ShareResult = ShareResult.COPY_LINK
