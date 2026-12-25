package com.xjtu.toolbox.community

import kotlinx.coroutines.flow.StateFlow

/** 已提交的 GitHub 登录身份；同一账号重新授权后会生成新的代次。 */
data class GithubViewer(val login: String, val generation: Long = 0)

/**
 * GitHub 账号：只管登录、退出，和带着登录去请求 GitHub。
 *
 * 用这个账号的功能（社区讨论区、PR 与 CI）各有各的接口，都从这里借登录，不直接碰令牌。
 * 存储在 `:shared:data`（Android、桌面）和 `web/`。
 */
interface GithubAccount {
    /** 已登录的 GitHub 用户名；null 表示未登录。 */
    val login: StateFlow<String?>

    /** 设备码授权拿到 token 后调：先查一次用户名，查得到才落盘。 */
    suspend fun signIn(accessToken: GithubDeviceAccessToken): Result<String>

    /** 退出登录：清掉本机 token。GitHub 那边的授权要用户自己去设置里撤销。 */
    fun signOut()

    /**
     * 读 GitHub REST 接口，[path] 从 `/repos/…` 写起。登录了就带上登录，没登录匿名读：
     * 公开仓库两种都行，匿名每个网络地址每小时只有 60 次。
     */
    suspend fun get(path: String): GithubHttpResponse
}

/** 社区讨论区：在 [GithubAccount] 上多一份讨论区的取数。 */
interface GithubSession : GithubAccount {
    /** 支持凭据热替换的宿主同时发布登录名与代次。 */
    val viewer: StateFlow<GithubViewer?>? get() = null

    fun isCurrent(owner: GithubViewer): Boolean {
        val bound = viewer
        return if (bound == null) login.value == owner.login else bound.value == owner
    }

    /** 带登录 token 的取数实现。 */
    val repository: GithubDiscussionsRepository

    /** 页面绑定的查看者；安全库宿主在实际取令牌时核对归属，防止排队操作借用新账号。 */
    fun repositoryFor(viewer: GithubViewer): GithubDiscussionsRepository = repository

    /** 仅当当前仍是弹窗展示的账号时才执行退出。 */
    fun signOutIfCurrent(viewer: GithubViewer) {
        if (isCurrent(viewer)) signOut()
    }
}

/** 「把一次 GET 发出去」的端口，各端一行实现。 */
fun interface GithubRestTransport {
    suspend fun get(url: String, headers: Map<String, String>): GithubHttpResponse
}

const val GITHUB_API_BASE = "https://api.github.com"

/**
 * [GithubAccount.get] 的公共实现。
 *
 * 带登录被拒时再匿名读一次：登录失效（401，同时清掉登录）不该连公开内容都看不了；
 * 403 可能是这个登录没有对应权限（应用授权范围比匿名还窄的接口是有的），限流的 403 不重试。
 */
suspend fun GithubRestTransport.getAs(token: String?, path: String, onUnauthorized: () -> Unit): GithubHttpResponse {
    require(path.startsWith("/")) { "只收站内路径" }
    val url = GITHUB_API_BASE + path
    val response = get(url, githubHeaders(token))
    if (token == null) return response
    val denied = response.status == 401 || (response.status == 403 && !githubApiExceptionOf(response).rateLimited)
    if (response.status == 401) onUnauthorized()
    return if (denied) get(url, githubHeaders(null)) else response
}
