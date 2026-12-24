package com.xjtu.toolbox.auth

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * 放进协程上下文后，其中的站点请求遇到会话失效时静默重登：需要短信验证就抛错，不发短信、不弹窗。
 * 只影响这一次调用，不像 [SiteSession.reAuthSilent] 那样由同一站点的并发请求共用。
 */
class SilentReAuth : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SilentReAuth>
}
