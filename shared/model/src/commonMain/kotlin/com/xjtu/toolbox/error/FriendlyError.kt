package com.xjtu.toolbox.error

import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.platform.NetworkFailure
import com.xjtu.toolbox.platform.classifyNetworkFailure
import kotlinx.coroutines.CancellationException

/** 「登录态失效」这一类失败。 */
interface SessionExpiredFailure

/** 当前操作归属于已失效的校园账号。 */
interface AccountSwitchedFailure

/** 统一认证拒绝本轮请求，其他站点也不能继续尝试。 */
interface CampusAuthenticationBlocked

/** 只有当前站点处于冷却期或需要交互认证。 */
interface SiteAuthenticationDeferred

/** 用户取消了登录验证：同一轮里剩下的请求不要再去登录，否则又弹一次。 */
interface AuthenticationCancelled

/** 消息本身就是给用户看的中文短句的异常（应用自己抛的，例如 `账号或密码无效`）。 */
interface UserFacingFailure

/** 异常 → 用户友好文案。 */
object FriendlyError {

    /** 应用自己抛出的错误里带的状态码，写法统一为 `HTTP 502`。 */
    private val HTTP_STATUS = Regex("""HTTP[ :]*(\d{3})""", RegexOption.IGNORE_CASE)
    private val CJK = Regex("[\\u4e00-\\u9fff]")

    /** 401 与「会话过期异常」共用同一句。 */
    private fun sessionExpired(language: ResolvedLanguage): String = when (language) {
        ResolvedLanguage.ZH_CN -> "登录已过期，请在「我的」中重新登录"
        ResolvedLanguage.EN -> "Session expired. Please sign in again in Profile."
    }

    private fun defaultActionText(language: ResolvedLanguage): String = when (language) {
        ResolvedLanguage.ZH_CN -> "完成此操作"
        ResolvedLanguage.EN -> "complete this action"
    }

    fun of(
        e: Throwable,
        defaultAction: String = defaultActionText(AppLocale.current),
        language: ResolvedLanguage = AppLocale.current,
    ): String {
        if (e is CancellationException) throw e
        when (e) {
            is SessionExpiredFailure -> return sessionExpired(language)
            // 这几类异常的消息是应用自己写的中文提示，直接可用
            is UserFacingFailure ->
                return e.message?.takeIf { it.isNotBlank() } ?: genericFailure(defaultAction, networkFailure = false, language)
        }
        val failure = classifyNetworkFailure(e)
        networkMessage(failure, language)?.let { return it }
        return fromStatusOrMessage(e, defaultAction, networkFailure = failure != null, language = language)
    }

    /** 构造随当前语言动态求值的友好错误文案。 */
    fun uiText(e: Throwable, actionResolver: (ResolvedLanguage) -> String): UiText {
        if (e is CancellationException) throw e
        return UiText.dynamic { lang -> of(e, actionResolver(lang), lang) }
    }

    /** HTTP 状态码对应的说明；非错误状态返回 null。 */
    fun forStatus(code: Int, language: ResolvedLanguage = AppLocale.current): String? = when (code) {
        401 -> sessionExpired(language)
        403 -> if (language == ResolvedLanguage.EN) "Access denied. You may need to sign in again." else "没有访问权限，可能需要重新登录"
        404 -> if (language == ResolvedLanguage.EN) "Service temporarily unavailable. Please try again later." else "服务暂不可用，请稍后再试"
        408, 504 -> if (language == ResolvedLanguage.EN) "Service timed out. Please try again later." else "服务响应超时，请稍后再试"
        in 500..599 -> if (language == ResolvedLanguage.EN) "Server error. Please try again later." else "服务器开小差了，请稍后再试"
        else -> null
    }

    /** 结构化判断是否为登录态失效 / 无权限（不依赖本地化后的错误文案）。 */
    fun isAuthFailure(e: Throwable): Boolean {
        if (e is SessionExpiredFailure) return true
        val status = HTTP_STATUS.find(e.message.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
        return status == 401 || status == 403
    }

    private fun networkMessage(failure: NetworkFailure?, language: ResolvedLanguage): String? = when (failure) {
        NetworkFailure.NO_HOST -> if (language == ResolvedLanguage.EN) "Unable to connect to the server. Please check your network." else "无法连接到服务器，请检查网络"
        NetworkFailure.TIMEOUT -> if (language == ResolvedLanguage.EN) "Request timed out. Please try again later." else "请求超时，请稍后重试"
        NetworkFailure.REFUSED -> if (language == ResolvedLanguage.EN) "Unable to reach the server. Please check your network or VPN settings." else "无法连接到服务器，请检查网络或 VPN 设置"
        NetworkFailure.TLS -> if (language == ResolvedLanguage.EN) "Secure connection failed. Please check your network (VPN/proxy)." else "安全连接失败，请检查网络环境（VPN/代理）"
        NetworkFailure.IO, null -> null
    }

    private fun genericFailure(defaultAction: String, networkFailure: Boolean, language: ResolvedLanguage): String =
        when (language) {
            ResolvedLanguage.ZH_CN -> if (networkFailure) "${defaultAction}失败：网络异常，请稍后重试" else "${defaultAction}失败，请稍后重试"
            ResolvedLanguage.EN -> if (networkFailure) "Failed to $defaultAction: network error, please try again later." else "Failed to $defaultAction. Please try again later."
        }

    private fun fromStatusOrMessage(
        e: Throwable,
        defaultAction: String,
        networkFailure: Boolean,
        language: ResolvedLanguage,
    ): String {
        val raw = e.message.orEmpty()
        HTTP_STATUS.find(raw)?.groupValues?.get(1)?.toIntOrNull()?.let { forStatus(it, language) }?.let { return it }
        // 应用自己写的中文提示原样给用户；英文的是 JDK / 库的内部消息，不能给
        if (raw.length <= 80 && CJK.containsMatchIn(raw)) return raw
        return genericFailure(defaultAction, networkFailure, language)
    }
}

private val CLOSED_NOTICE = Regex(
    "(未|没|没有|尚未|暂不)开放|(未|尚未|还没|没有)(到[^，。；]{0,8}时间|开始)|不在[^，。；]{0,8}时间|非[^，。；]{0,6}时间|暂停(服务|开放|预约|办理)|维护中|系统维护",
)

/**
 * 学校说的是「没开放、还没到时间、在维护」，不是哪里坏了。学校的接口不给这类情况单独的状态码，只有一句话，所以按话来认；
 * 只认短句，免得长正文里碰巧带了这几个字。
 */
fun isClosedNotice(message: String): Boolean = message.length <= 120 && CLOSED_NOTICE.containsMatchIn(message)
