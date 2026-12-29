package com.xjtu.toolbox.community

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import kotlin.concurrent.Volatile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 社区的 GitHub 登录态。 */
class SecureGithubSession internal constructor(private val store: KeyValueStore) : GithubSession {

    private val lock = Any()
    private var loginAttempt = 0L
    private var generation = 0L
    private fun storedLogin() = store.getString(KEY_LOGIN)?.takeIf {
        it.isNotBlank() && !store.getString(KEY_TOKEN).isNullOrBlank()
    }
    private val _login = MutableStateFlow(storedLogin())
    override val login: StateFlow<String?> = _login.asStateFlow()

    private val _viewer = MutableStateFlow(_login.value?.let { GithubViewer(it, generation) })
    override val viewer: StateFlow<GithubViewer?> = _viewer.asStateFlow()

    // 始终同一个对象、每次请求现取登录态：社区页拿它当 remember 的键，重新登录后旧页面也要接着能用。
    // 要绑定某一次登录的用 [repositoryFor]。
    override val repository: GithubDiscussionsRepository = discussions { _viewer.value }

    override fun repositoryFor(viewer: GithubViewer): GithubDiscussionsRepository = discussions { viewer }

    private fun discussions(bound: () -> GithubViewer?) = HttpGithubDiscussionsRepository(
        token = { tokenFor(bound()) },
        transport = GithubHttpTransport { url, headers, body ->
            val owner = synchronizedBlock(lock) {
                val active = _viewer.value ?: throw GithubSignedOutException()
                if (bound() != active) throw GithubSignedOutException()
                active
            }
            val response = githubTransport.post(url, headers, body)
            synchronizedBlock(lock) {
                if (_viewer.value != owner) throw GithubSignedOutException()
                if (response.status == 401) {
                    val current = store.getString(KEY_TOKEN)
                    if (current != null && headers["Authorization"] == "Bearer $current") clearLocked()
                }
            }
            response
        },
    )

    fun token(): String? = tokenFor(_viewer.value)

    override suspend fun get(path: String): GithubHttpResponse {
        val bound = synchronizedBlock(lock) { _viewer.value }
        val activeToken = tokenFor(bound)
        return githubRestTransport.getAs(activeToken, path) {
            synchronizedBlock(lock) {
                if (bound != null && _viewer.value == bound) {
                    val current = store.getString(KEY_TOKEN)
                    if (current != null && current == activeToken) clearLocked()
                }
            }
        }
    }

    private fun tokenFor(viewer: GithubViewer?): String? = synchronizedBlock(lock) {
        val active = _viewer.value
        if (active == null || viewer != active) null
        else store.getString(KEY_TOKEN)?.takeIf { it.isNotBlank() }
    }

    /** 进程单例可能比设备解锁态更长寿，复用界面前需先核对安全库状态。 */
    internal fun canReopen(): Boolean = synchronizedBlock(lock) {
        storedLogin() == _viewer.value?.login
    }

    override suspend fun signIn(accessToken: GithubDeviceAccessToken): Result<String> = githubRunCatching {
        require(accessToken.accessToken.isNotBlank() && accessToken.accessToken.none { it.isWhitespace() || it.isISOControl() })
        val request = synchronizedBlock(lock) { ++loginAttempt }
        val probe = HttpGithubDiscussionsRepository(token = { accessToken.accessToken })
        val name = probe.viewerLogin().getOrThrow()
        require(name.isNotBlank())
        val caller = currentCoroutineContext()
        synchronizedBlock(lock) {
            caller.ensureActive()
            check(loginAttempt == request)
            // 由 login 键统一提交这一对数据；即使写入中途重启，也不得将新令牌关联到旧用户名。
            store.remove(KEY_LOGIN)
            try {
                try {
                    store.putStringDurably(KEY_TOKEN, accessToken.accessToken)
                    store.putStringDurably(KEY_LOGIN, name)
                } catch (error: Exception) {
                    // 系统密钥库打不开时存不进磁盘：先登上，这次能用，重启后再登
                    Log.w("SecureGithubSession", "登录没能存到本机：${error.message}") // l10n-ignore
                    store.putString(KEY_TOKEN, accessToken.accessToken)
                    store.putString(KEY_LOGIN, name)
                }
                _viewer.value = GithubViewer(name, ++generation)
                _login.value = name
            } catch (error: Exception) {
                _viewer.value = null
                _login.value = null
                runCatching { store.remove(KEY_TOKEN) }
                throw error
            }
        }
        name
    }

    override fun signOut() = synchronizedBlock(lock) { clearLocked() }

    override fun signOutIfCurrent(viewer: GithubViewer) {
        synchronizedBlock(lock) { if (_viewer.value == viewer) clearLocked() }
    }

    private fun clearLocked() {
        loginAttempt++
        val previous = _login.value
        store.remove(KEY_TOKEN)
        _viewer.value = null
        _login.value = null
        store.remove(KEY_LOGIN)
        previous?.takeIf { it.matches(Regex("[A-Za-z0-9-]{1,39}")) }?.let { clearLegacyGithubImages?.invoke(it) }
    }

    companion object {
        private const val KEY_TOKEN = "token"
        private const val KEY_LOGIN = "login"

        /** 存储名，不能改（老登录态在这个文件里）。 */
        internal const val STORE_NAME = "github_community"
        internal fun isStorageKey(key: String) = key == KEY_LOGIN || key == KEY_TOKEN

        @Volatile private var instance: SecureGithubSession? = null

        /** 安全库上锁时不得阻塞其他首页卡片加载，也不得擦除既有凭据。 */
        fun available(): GithubSession? = try {
            val cached = instance
            if (cached == null) get() else cached.takeIf { it.canReopen() }
        } catch (_: com.xjtu.toolbox.platform.SecureStoreUnavailable) {
            null
        }

        /** 进程级单例：两个界面必须拿到同一份登录态。 */
        fun get(): SecureGithubSession = instance ?: synchronizedBlock(this) {
            instance ?: SecureGithubSession(secureKeyValueStore(STORE_NAME)).also { instance = it }
        }
    }
}
