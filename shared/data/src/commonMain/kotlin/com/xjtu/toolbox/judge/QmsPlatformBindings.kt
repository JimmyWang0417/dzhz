package com.xjtu.toolbox.judge

expect abstract class QmsSite

internal expect suspend fun QmsSite.requestQms(query: QmsRequest): Pair<Int, String>
