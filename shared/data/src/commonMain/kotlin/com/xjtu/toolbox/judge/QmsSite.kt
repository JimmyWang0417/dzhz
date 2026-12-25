package com.xjtu.toolbox.judge

/** 学生评教站点会话抽象（JVM/Android 为 SiteSession，Ktor/iOS 为独立封装）。 */
expect abstract class QmsSite

/** 在评教会话内发送单次请求，返回状态码与响应文本。 */
internal expect suspend fun QmsSite.requestQms(query: QmsRequest): Pair<Int, String>
