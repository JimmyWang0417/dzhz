package com.xjtu.toolbox.ss

expect abstract class SsActivitySite

internal expect suspend fun SsActivitySite.activityCall(query: SsActivityRequest): Pair<Int, String>

internal expect suspend fun SsActivitySite.activityCover(url: String, referer: String): ByteArray?
