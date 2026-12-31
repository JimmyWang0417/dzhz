package com.xjtu.toolbox.auth

/**
 * 一个登录好的站点。取数类只认它：带什么凭证、怎样算登录失效、什么时候重登，都在实现里。
 * 安卓、桌面、网页服务端的实现是 `SiteSession`，iOS 的是 `CampusChannel`。
 */
interface SiteChannel {
    val siteName: String

    /** 每重登一次加一。滑块验证码这类只在当次登录里有效的东西，用它判断还能不能用。 */
    val loginEpoch: Long

    /** 登录时换到的凭证，键名见 [SiteRules]；没登录时为 null。 */
    fun token(name: String): String?

    /** 参数见 [SiteLoginState.ensure]。 */
    suspend fun ensureLogin(
        force: Boolean = false,
        staleEpoch: Long = -1L,
        userInitiated: Boolean = false,
        silent: Boolean = false,
    )

    /**
     * 带着登录状态发一次请求，正文读完才交回。登录失效时先重登，再按 [call] 决定重发还是抛 [AuthExpiredException]。
     * 其余状态码原样交回，由取数类解释。
     *
     * @param method 请求方法；不写时有正文发 POST，没有发 GET。
     * @param followRedirects 地址来自学校返回的数据时传 false，跳转后的去向由调用方先核对。
     */
    suspend fun send(
        request: CasRequest,
        call: SiteCall,
        method: String? = null,
        followRedirects: Boolean = call == SiteCall.READ,
    ): SiteReply

    /**
     * 取页面里引用的图片，取不到为 null。只带 cookie，不带令牌也不重登：图片可能在别的主机上，令牌不能跟过去。
     */
    suspend fun image(url: String, referer: String? = null): ByteArray?
}

/** 一个请求能不能再发一次。学校的查询接口大多用 POST，不能只看方法。 */
enum class SiteCall {
    /** 只读数据，重登后再发一次。 */
    READ,

    /** 会改数据，但重复一次结果一样（标已读、取消、签到）。只在被登录拦下、学校没有执行时补发。 */
    REPEATABLE,

    /** 会改数据，任何情况都只发一次。 */
    SUBMIT,

    /** 发一次，状态码和正文原样交回，不判断登录失效。站点自己有另一套登录、或会用 403 拒绝个别栏目时用。 */
    RAW,
}

/** 读完的响应。 */
class SiteReply(
    val code: Int,
    /** 跟完跳转后的地址。经网关访问时是网关的地址。 */
    val url: String,
    val bytes: ByteArray,
    val contentType: String = "",
    val location: String? = null,
    decode: (ByteArray) -> String = { it.decodeToString() },
) {
    val text: String by lazy { decode(bytes) }
    val isSuccessful: Boolean get() = code in 200..299
}

/** 状态码不是 2xx 就抛 [CampusHttpError]。 */
internal fun SiteReply.requireSuccess(): SiteReply = also { if (!isSuccessful) throw CampusHttpError(code) }

/** 查询。 */
suspend fun SiteChannel.read(request: CasRequest): SiteReply = send(request, SiteCall.READ)
