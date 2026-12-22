package com.xjtu.toolbox.community

import kotlinx.coroutines.flow.StateFlow

/** A committed GitHub identity. Reauthorizing the same name starts a new generation. */
data class GithubViewer(val login: String, val generation: Long = 0)

/** 社区登录态（契约在 :core，存储在 `:data`）。 */
interface GithubSession {
    /** 已登录的 GitHub 用户名；null 表示未登录。 */
    val login: StateFlow<String?>

    /** Hosts with replaceable credentials publish the name and its generation together. */
    val viewer: StateFlow<GithubViewer?>? get() = null

    fun isCurrent(owner: GithubViewer): Boolean {
        val bound = viewer
        return if (bound == null) login.value == owner.login else bound.value == owner
    }

    /** 带登录 token 的取数实现。 */
    val repository: GithubDiscussionsRepository

    /** 页面绑定的查看者。安全库宿主在实际取令牌时检查归属，防止排队的旧操作借用新账号。 */
    fun repositoryFor(viewer: GithubViewer): GithubDiscussionsRepository = repository

    /** 设备码授权拿到 token 后调：先查一次用户名，查得到才落盘。 */
    suspend fun signIn(accessToken: GithubDeviceAccessToken): Result<String>

    /** 退出登录：清掉本机 token。GitHub 那边的授权要用户自己去设置里撤销。 */
    fun signOut()

    /** 仅退出弹窗所显示的账号。 */
    fun signOutIfCurrent(viewer: GithubViewer) {
        if (isCurrent(viewer)) signOut()
    }
}
