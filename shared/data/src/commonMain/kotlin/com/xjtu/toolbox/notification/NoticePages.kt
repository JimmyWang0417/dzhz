package com.xjtu.toolbox.notification

import kotlinx.io.IOException

/** 这个站此刻整站取不到（连不上、过不了人机验证）：不再逐个去试它的备选路径。 */
internal open class NoticeSiteBlocked(message: String, cause: Throwable? = null) : IOException(message, cause)

/** 取学校各网站的公开页面，不带登录信息。人机验证、断网站点怎么处理，各端网络库不同。 */
internal interface NoticePages {
    /** 取一页正文。列表页不存在时返回空串，由解析那边换备选路径；整站取不到抛 [NoticeSiteBlocked]。 */
    suspend fun page(url: String): String

    /** OA 的检索是表单提交，直接发。 */
    suspend fun submit(request: OaNoticeRequest): String

    /** 刚连不上过，这会儿不必再试。 */
    fun unreachable(source: NotificationSource): Boolean = false

    /** 用户重新搜索时再给它一次机会。 */
    fun forgetFailure(source: NotificationSource) {}
}
