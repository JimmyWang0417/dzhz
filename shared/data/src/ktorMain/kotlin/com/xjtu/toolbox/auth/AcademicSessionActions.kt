package com.xjtu.toolbox.auth

import com.xjtu.toolbox.lms.LmsAttachment
import com.xjtu.toolbox.lms.LmsDownloadBody
import com.xjtu.toolbox.lms.LmsLogin
import com.xjtu.toolbox.lms.LmsSavedAttachment
import com.xjtu.toolbox.lms.readLmsAttachment
import com.xjtu.toolbox.lms.readLmsMedia
import com.xjtu.toolbox.lms.streamLmsAttachment
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException

/** 思源学堂使用独立的 identity1 PKCE 浏览器会话，不能复用一网通办探活。 */
internal suspend fun CampusSession.prepareLmsBrowserSso(): Unit = inSession {
    lmsWebSso.withLock {
        val site = ensure(LoginType.LMS, interactive = true)
        val alive = probeLmsBrowserSso(site) ?: return@withLock
        if (!alive) {
            invalidateSite(LoginType.LMS, site)
            currentCoroutineContext().ensureActive()
            ensure(LoginType.LMS, interactive = true)
        }
        currentCoroutineContext().ensureActive()
    }
}

private suspend fun CampusSession.probeLmsBrowserSso(site: XJTULogin): Boolean? = try {
    val response = site.client.exchange(
        CasRequest(LmsLogin.Pkce.create().authorizeUrl()),
        followRedirects = true,
    )
    currentCoroutineContext().ensureActive()
    response.casUrl.host.equals(LmsLogin.HOST, ignoreCase = true)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: IOException) {
    currentCoroutineContext().ensureActive()
    // 探活失败无法断定会话失效，留给浏览器自行完成跳转登录。
    null
}

/** 读取思源学堂附件字节，跳往签名媒体域时切换至匿名禁跳转客户端。 */
internal suspend fun CampusSession.lmsAttachment(
    raw: String,
    name: String,
    mime: String,
    anonymous: HttpClient,
): LmsAttachment = inSession {
    readLmsAttachment(
        raw,
        name,
        mime,
        readLms = { url ->
            lmsFile(CasRequest(url, mapOf("Referer" to LmsLogin.COURSES_URL, "Accept" to "*/*")))
        },
        readMedia = { url -> anonymous.readLmsMedia(url) },
    )
}

/** 流式保存思源学堂附件（支持站内直连或匿名媒体跳板）。 */
internal suspend fun CampusSession.saveLmsAttachment(
    raw: String,
    name: String,
    mime: String,
    anonymous: HttpClient,
    write: (ByteArray) -> Unit,
): LmsSavedAttachment = inSession {
    val body = LmsDownloadBody(name, mime, write)
    val streamHook = CasStreamHook { _, response -> body.receive(response, mayBeLogin = true) }
    streamLmsAttachment(
        raw,
        body,
        readLms = { url ->
            lmsFile(CasRequest(url, mapOf("Referer" to LmsLogin.COURSES_URL, "Accept" to "*/*")), streamHook)
        },
        anonymous = anonymous,
    )
}

