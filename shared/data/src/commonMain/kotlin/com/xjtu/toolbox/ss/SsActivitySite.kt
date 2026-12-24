package com.xjtu.toolbox.ss

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.CasResponse

/** 学工活动站点会话抽象（JVM/Android 为 SiteSession，Ktor/iOS 为独立封装）。 */
expect abstract class SsActivitySite

/** 执行一次学工活动接口调用，返回状态码与响应文本。 */
internal expect suspend fun SsActivitySite.activityCall(query: SsActivityRequest): Pair<Int, String>

/** 读取活动封面图片字节。 */
internal expect suspend fun SsActivitySite.activityCover(url: String, referer: String): ByteArray?

/** 学工档案站点会话抽象（JVM/Android 为 SiteSession，Ktor/iOS 为 CasClient）。 */
expect abstract class SsProfileSite

/** 执行一次学工档案站点请求。 */
internal expect suspend fun SsProfileSite.profileCall(request: CasRequest): CasResponse
