package com.xjtu.toolbox.community

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.SecureStoreUnavailable
import com.xjtu.toolbox.platform.secureKeyValueStore
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/** 仅在后台工作线程创建。每次任务重新打开安全库，不依赖前台进程的会话单例。 */
internal fun backgroundCommunityReader(
    engine: HttpClientEngine,
    openStore: () -> KeyValueStore = { secureKeyValueStore(SecureGithubSession.STORE_NAME) },
): BackgroundCommunityReader? {
    try {
        val session = SecureGithubSession(openStore())
        val login = session.login.value ?: return null
        val token = session.token() ?: return null
        // login 是前台最后提交的键。换号写入过程中读到不完整或变化的组合就跳过本轮。
        if (!session.canReopen() || session.token() != token) return null
        return BackgroundCommunityReader(login, session, token, GithubAuthClient(engine))
    } catch (_: SecureStoreUnavailable) {
        return null
    }
}

/** 一次调度绑定一个 GitHub 身份。校园账号与用户开关由调用方独立复核。 */
internal class BackgroundCommunityReader(
    val login: String,
    private val session: SecureGithubSession,
    token: String,
    private val client: GithubAuthClient,
) {
    private val boundToken = MutableStateFlow<String?>(token)

    // 跨进程不能依赖 viewer.generation。只允许使用打开时的令牌，失效后不自动换用新令牌。
    fun isCurrent(): Boolean {
        val expected = boundToken.value ?: return false
        val matches = try {
            session.canReopen() && session.token() == expected
        } catch (_: SecureStoreUnavailable) {
            false
        }
        if (!matches) boundToken.value = null
        return matches && boundToken.value != null
    }

    private val repository = GraphQlGithubDiscussionsRepository(
        token = { boundToken.value },
        transport = GithubHttpTransport { url, headers, body ->
            currentCoroutineContext().ensureActive()
            if (!isCurrent()) throw GithubSignedOutException()
            client.post(url, headers, body)
        },
        // 401 只使本轮读取失效。后台不清除或修改安全库中的凭据。
        onUnauthorized = { boundToken.value = null },
        dispatcher = Dispatchers.IO,
    )

    suspend fun activity(): Result<List<CommunityActivity>> = withContext(Dispatchers.IO) {
        val result = repository.activity(CommunityRepo.OWNER, CommunityRepo.NAME, login)
        currentCoroutineContext().ensureActive()
        if (isCurrent()) result else Result.failure(GithubSignedOutException())
    }

    fun close() {
        boundToken.value = null
        client.close()
    }
}
