package com.xjtu.toolbox.community

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.secureKeyValueStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** GitHub 账号的登录态，社区讨论区、PR 与 CI 共用。 */
class SecureGithubSession internal constructor(private val store: KeyValueStore) : GithubSession {

    // 键值缝上没有 `getString(key, default)` 那一档（`SharedPreferences` 才有）——键不存在就是 null，
    // 而 `store.getString(KEY_LOGIN, null)` 与 `getString(KEY_LOGIN)` 语义本来就一样，调用方自己给默认值。
    private val _login = MutableStateFlow(store.getString(KEY_LOGIN)?.takeIf { token() != null })
    override val login: StateFlow<String?> = _login.asStateFlow()

    override val repository = HttpGithubDiscussionsRepository(token = ::token, onUnauthorized = ::signOut)

    fun token(): String? = store.getString(KEY_TOKEN)?.takeIf { it.isNotBlank() }

    override suspend fun get(path: String): GithubHttpResponse =
        OkHttpGithubTransport.rest.getAs(token(), path, ::signOut)

    /**
     * 给一次请求带上登录，用来下载要登录的文件。只认 GitHub 的接口域名；
     * 之后跳去别的域名时 okhttp 会自己摘掉这个头。
     */
    fun authorize(request: okhttp3.Request): okhttp3.Request {
        val token = token()?.takeIf { request.url.isHttps && request.url.host == "api.github.com" } ?: return request
        return request.newBuilder().header("Authorization", "Bearer $token").build()
    }

    /** 设备码授权拿到 token 后调：先用它查一次用户名，查得到才落盘。 */
    override suspend fun signIn(accessToken: GithubDeviceAccessToken): Result<String> {
        val probe = HttpGithubDiscussionsRepository(token = { accessToken.accessToken })
        return probe.viewerLogin().onSuccess { name ->
            store.putString(KEY_TOKEN, accessToken.accessToken)
            store.putString(KEY_LOGIN, name)
            _login.value = name
        }
    }

    override fun signOut() {
        // 图片上传已移除；dev 版存过的图床令牌在退出时顺手清掉
        _login.value?.takeIf { it.matches(Regex("[A-Za-z0-9-]{1,39}")) }?.let { name ->
            secureKeyValueStore("community_images_${name.lowercase()}").clear()
        }
        store.remove(KEY_TOKEN)
        store.remove(KEY_LOGIN)
        _login.value = null
    }

    companion object {
        private const val KEY_TOKEN = "token"
        private const val KEY_LOGIN = "login"

        /** 存储名，不能改（老登录态在这个文件里）。 */
        private const val STORE_NAME = "github_community"

        @Volatile private var instance: SecureGithubSession? = null

        /** 进程级单例：两个界面必须拿到同一份登录态。 */
        fun get(): SecureGithubSession = instance ?: synchronized(this) {
            instance ?: SecureGithubSession(secureKeyValueStore(STORE_NAME)).also { instance = it }
        }
    }
}
