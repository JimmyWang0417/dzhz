package com.xjtu.toolbox.web

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.xjtu.toolbox.auth.MfaDialogHost
import com.xjtu.toolbox.auth.MfaDialogRequest
import com.xjtu.toolbox.auth.MfaDialogSource
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.web.l10n.WebStrings
import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.encodedPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 页面根部的短信验证：不管哪一页的请求让 serve 去登录，验证码都在这里填。弹窗和手机、桌面是同一个（[MfaDialogHost]）。
 * 全页只挂一次，要在各个提前返回的分支之前。
 */
@Composable
internal fun WebMfaHost(session: WebServeSession) {
    val scope = rememberCoroutineScope()
    val source = remember(session) { WebMfaSource(scope, session::mfa, session::submitMfa, session::cancelMfa) }
    LaunchedEffect(source) { source.watch(serveActivity.waiting) }
    MfaDialogHost(source)
}

/** 有几件事正等着 serve 回话。等验证码时，是那一发请求一直不返回，所以只在有事等着时才去问。 */
internal class ServeActivity {
    private val count = MutableStateFlow(0)
    val waiting: StateFlow<Int> = count

    fun begin() = count.update { it + 1 }
    fun end() = count.update { (it - 1).coerceAtLeast(0) }
}

/** 全页唯一的那一份，和 [serveToken] 一样。 */
internal val serveActivity = ServeActivity()

/** 数着发给 serve 的请求；问验证码的那一发自己不算，不然会一直问下去。 */
internal fun serveActivityPlugin(activity: ServeActivity, origin: () -> String) = createClientPlugin("ServeActivity") {
    on(Send) { request ->
        val path = request.url.encodedPath
        if (!path.startsWith("/api/") || path == MFA_PATH || !isServeOrigin(request.url.buildString(), origin())) {
            return@on proceed(request)
        }
        activity.begin()
        try {
            proceed(request)
        } finally {
            activity.end()
        }
    }
}

/** 把 serve 上挂起的那条询问（只能轮询）变成 [MfaDialogHost] 认得的样子。 */
internal class WebMfaSource(
    private val scope: CoroutineScope,
    private val poll: suspend () -> Result<MfaState>,
    private val submit: suspend (id: String?, code: String) -> Result<MfaState>,
    private val cancel: suspend (id: String?) -> Result<MfaState>,
) : MfaDialogSource {
    private val active = MutableStateFlow<Request?>(null)
    override val activeMfaRequest: StateFlow<MfaDialogRequest?> = active

    /** 用户取消掉的那一条：serve 收掉它之前还会被问到，别又弹出来。 */
    private var dismissed: Request? = null

    /** 登录在 serve 上跑，这里登不登记它都照样等。 */
    override fun attachMfaHost(): () -> Unit = {}

    /** [waiting] 不为 0 时每隔 [MFA_POLL_INTERVAL_MS] 问一次；先等一拍再问，平常的请求早就回来了，不会多打一发。 */
    suspend fun watch(waiting: StateFlow<Int>) = waiting.map { it > 0 }.distinctUntilChanged().collectLatest { busy ->
        if (!busy) {
            active.value = null
            return@collectLatest
        }
        while (true) {
            delay(MFA_POLL_INTERVAL_MS)
            // 这一次没问到就留着弹窗，下一次再说
            poll().onSuccess(::show)
        }
    }

    private fun show(state: MfaState) {
        val current = active.value
        when {
            !state.pending -> active.value = null
            state.id == dismissed?.id && dismissed != null -> Unit
            current != null && current.id == state.id -> current.rejections.value = state.rejections ?: 0
            else -> active.value = Request(state.id, state.siteName ?: WebStrings.current.mfaDefaultSite, state.rejections ?: 0)
        }
    }

    private inner class Request(val id: String?, override val siteName: String, rejected: Int) : MfaDialogRequest {
        override val rejections = MutableStateFlow(rejected)

        /** serve 不把手机号发到浏览器；它在第一次被问到时已经让学校发了短信。 */
        override suspend fun getPhoneNumber(): String = ""

        override fun submit(code: String): Boolean {
            scope.launch {
                this@WebMfaSource.submit(id, code).onFailure {
                    showBriefMessage(WebStrings.current.mfaSubmitFailed)
                    // 换一条一样的：弹窗从「验证中」回到能重新输入
                    if (active.value === this@Request) active.value = Request(id, siteName, rejections.value)
                }
            }
            return true
        }

        override fun cancel(): Boolean {
            dismissed = this
            active.value = null
            scope.launch {
                this@WebMfaSource.cancel(id).onSuccess(::show).onFailure {
                    dismissed = null
                    showBriefMessage(WebStrings.current.mfaCancelFailed)
                }
            }
            return true
        }
    }
}

internal const val MFA_POLL_INTERVAL_MS = 2_000L
private const val MFA_PATH = "/api/session/mfa"
