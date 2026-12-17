package com.xjtu.toolbox.community

import com.xjtu.toolbox.platform.KeyValueStore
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
    private var generation = 0L
    private val _login = MutableStateFlow(store.getString(KEY_LOGIN)?.takeIf {
        it.isNotBlank() && !store.getString(KEY_TOKEN).isNullOrBlank()
    })
    override val login: StateFlow<String?> = _login.asStateFlow()

    override val repository = HttpGithubDiscussionsRepository(
        token = ::token,
        transport = GithubHttpTransport { url, headers, body ->
            val owner = synchronizedBlock(lock) { generation }
            val response = githubTransport.post(url, headers, body)
            synchronizedBlock(lock) {
                if (generation != owner) throw GithubSignedOutException()
                if (response.status == 401) {
                    val current = store.getString(KEY_TOKEN)
                    if (current != null && headers["Authorization"] == "Bearer $current") clearLocked()
                }
            }
            response
        },
    )

    fun token(): String? = synchronizedBlock(lock) {
        if (_login.value == null) null else store.getString(KEY_TOKEN)?.takeIf { it.isNotBlank() }
    }

    override suspend fun signIn(accessToken: GithubDeviceAccessToken): Result<String> = githubRunCatching {
        require(accessToken.accessToken.isNotBlank() && accessToken.accessToken.none { it.isWhitespace() || it.isISOControl() })
        val request = synchronizedBlock(lock) { ++generation }
        val probe = HttpGithubDiscussionsRepository(token = { accessToken.accessToken })
        val name = probe.viewerLogin().getOrThrow()
        require(name.isNotBlank())
        val caller = currentCoroutineContext()
        synchronizedBlock(lock) {
            caller.ensureActive()
            check(generation == request)
            // The login key commits the pair. A partial write must never associate a new token
            // with an old login, including after an interrupted process restart.
            store.remove(KEY_LOGIN)
            _login.value = null
            try {
                store.putStringDurably(KEY_TOKEN, accessToken.accessToken)
                store.putStringDurably(KEY_LOGIN, name)
                _login.value = name
            } catch (error: Exception) {
                runCatching { store.remove(KEY_TOKEN) }
                throw error
            }
        }
        name
    }

    override fun signOut() = synchronizedBlock(lock) { clearLocked() }

    private fun clearLocked() {
        generation++
        val previous = _login.value
        store.remove(KEY_TOKEN)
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

        /** A locked vault must not prevent loading the other home cards or erase credentials. */
        fun available(): GithubSession? = try {
            get()
        } catch (_: com.xjtu.toolbox.platform.SecureStoreUnavailable) {
            null
        }

        /** 进程级单例：两个界面必须拿到同一份登录态。 */
        fun get(): GithubSession = instance ?: synchronizedBlock(this) {
            instance ?: SecureGithubSession(secureKeyValueStore(STORE_NAME)).also { instance = it }
        }
    }
}
