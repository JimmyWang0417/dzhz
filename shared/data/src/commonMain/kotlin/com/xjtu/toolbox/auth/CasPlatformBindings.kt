package com.xjtu.toolbox.auth

/** 平台侧 CAS 会话 HTTP 客户端（JVM/Android 为 OkHttpClient，iOS 等 Native 端为 Ktor 封装）。 */
expect class CasClient

/** 平台侧带鉴权头的单次请求对象。 */
expect class CasAuthRequest

/** 平台侧 Cookie 存储抽象（JVM/Android 为 OkHttp CookieJar，Native 端为 Ktor CookiesStorage）。 */
expect interface CasCookieJar

/** 平台侧 HTTP 响应（保留状态码与跳转链访问接口）。 */
expect class CasResponse {
    val code: Int
}

/** 平台侧 URL 对象（JVM/Android 为 OkHttp HttpUrl，Native 端为 Ktor Url）。 */
expect class CasUrl {
    val host: String
    val port: Int
}

/** 平台侧可跨协程/线程互斥的登录闸门锁。 */
internal expect class CasLock(fair: Boolean) {
    fun unlock()
}

/** 获取闸门锁；Native 端会绑定当前 [client] 的调用上下文以响应取消。 */
internal expect fun CasLock.lock(client: CasClient? = null)

/** 节流等待指定毫秒数；Native 端使用协程挂起等待。 */
internal expect fun casPause(millis: Long, client: CasClient?)

/** 返回用于设备指纹兜底种子的架构标识。 */
internal expect fun casArchitecture(): String

/** 对表单或查询参数值执行 application/x-www-form-urlencoded 编码。 */
internal expect fun casUrlEncoded(value: String): String

/** 提取 CAS 登录 URL 中的 `service` 参数并解码。 */
internal expect fun casService(url: String): String

/** 安全解析 URL 字符串，格式非法时返回 null。 */
internal expect fun casUrlOrNull(url: String): CasUrl?

/** 经 WebVPN 代理时还原原始 URL，直连时原样返回。 */
internal expect fun casPlainUrl(url: CasUrl): CasUrl

/** 判断目标 URL 是否已落在指定站点域名（兼容直连与 WebVPN）。 */
internal expect fun casAtSite(url: String, host: String): Boolean

/** 是否为 HTTPS 协议地址。 */
internal expect val CasUrl.isHttps: Boolean

/** 编码后的路径部分（不含查询串与锚点）。 */
internal expect val CasUrl.casEncodedPath: String

/** 读取查询参数值，不存在时返回 null。 */
internal expect fun CasUrl.casParameter(key: String): String?

/** 读取同名查询参数的最后一个值，不存在时返回 null。 */
internal expect fun CasUrl.casLastParameter(key: String): String?

/** 基于当前 URL 解析相对或绝对跳转地址，非法时返回 null。 */
internal expect fun CasUrl.casResolve(location: String): CasUrl?

/** 将 URL 改写为指定主机的 HTTPS 443 端口地址。 */
internal expect fun CasUrl.casHttpsHost(host: String): CasUrl

/** 替换或新增查询参数并返回新 URL。 */
internal expect fun CasUrl.casSetParameter(key: String, value: String): CasUrl

/** 响应对应的最终请求地址（经网关时为逻辑地址）。 */
internal expect val CasResponse.casUrl: CasUrl

/** 返回响应最终 URL（同 [casUrl]）。 */
internal expect fun CasResponse.casResponseUrl(): CasUrl

/** 读取响应体文本。 */
internal expect fun CasResponse.casText(): String

/** 读取指定响应头的首个值。 */
internal expect fun CasResponse.casHeader(name: String): String?

/** 读取指定响应头的全部值。 */
internal expect fun CasResponse.casHeaders(name: String): List<String>

/** 读取响应体原始字节。 */
internal expect fun CasResponse.casBytes(): ByteArray

/** 按 GB18030 解码，学校老系统用。 */
internal expect fun decodeCampusGbk(bytes: ByteArray): String

/**
 * 正文可能是 UTF-8 也可能是 GBK：老系统回 GBK，经 WebVPN 网关时会被转成 UTF-8。
 * 先按 UTF-8 宽松解，出现替换字符说明不是，再按 GB18030 解一遍。
 */
fun decodeCampusText(bytes: ByteArray): String {
    val utf8 = bytes.decodeToString()
    return if ('\uFFFD' in utf8) decodeCampusGbk(bytes) else utf8
}

/** 释放响应关联的底层资源（已完整缓冲到内存的平台可为空操作）。 */
internal expect fun CasResponse.casClose()

/** 使用响应并在退出时关闭底层资源，保留业务异常并将关闭异常作为 suppressed 附加上去。 */
internal inline fun <T> CasResponse.casUse(block: (CasResponse) -> T): T {
    var failure: Throwable? = null
    return try {
        block(this)
    } catch (error: Throwable) {
        failure = error
        throw error
    } finally {
        if (failure == null) {
            casClose()
        } else {
            try {
                casClose()
            } catch (closeError: Throwable) {
                failure.addSuppressed(closeError)
            }
        }
    }
}

/** 读取指定 URL 与名称对应的 Cookie 值。 */
internal expect fun CasClient.casCookieValue(url: String, name: String): String?

/** 写入站点根路径的安全会话 Cookie。 */
internal expect fun CasClient.casSaveSessionCookie(baseUrl: String, value: String)

/** 执行常规认证请求（允许跟随重定向）。 */
internal expect fun CasClient.casCall(request: CasRequest): CasResponse

/** 执行已构造好的鉴权请求对象。 */
internal expect fun CasClient.casCall(request: CasAuthRequest): CasResponse

/** 执行单跳请求（不跟随重定向）。 */
internal expect fun CasClient.casSingleHop(request: CasRequest): CasResponse

/** 将公共请求描述包装为指定站点的鉴权请求对象。 */
internal expect fun casAuthRequest(request: CasRequest, host: String): CasAuthRequest

/** 构建或派生站点专用的 [CasClient]，并接入落地页短路检查。 */
internal expect fun casClient(
    existingClient: CasClient?,
    cookieJar: CasCookieJar?,
    requireHttpsCredentials: Boolean,
    isLanding: (CasUrl) -> Boolean,
): CasClient

/** 收集整条跳转链上的请求地址与 Location 候选，用于识别带票据落地页。 */
internal expect fun CasResponse.casLandingUrls(): Sequence<CasUrl>

/** 返回按先后顺序排列的跳转链请求地址列表。 */
internal expect fun CasResponse.casRoute(): List<CasUrl>

/** 在认证初始化异常时输出脱敏后的完整跳转链诊断日志。 */
internal expect fun CasResponse.logErrorChain(tag: String, loginUrl: String)
