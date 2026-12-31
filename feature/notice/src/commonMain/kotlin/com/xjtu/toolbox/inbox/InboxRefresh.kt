package com.xjtu.toolbox.inbox

import com.xjtu.toolbox.error.AuthenticationCancelled
import kotlinx.coroutines.CancellationException

/**
 * 下拉刷新：先拉学校那几路，再做本端专属的补拉（现查图书馆座位、作业）。学校那几路失败时照样补拉，之后再抛出。
 *
 * 用户取消了登录验证就不补拉：补拉也要登录，会再发一条短信、再弹一次。
 */
internal suspend fun InboxSource.refreshWithLocal(account: String?, data: InboxData) {
    val failure = try {
        refresh(account)
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e
    }
    if (failure !is AuthenticationCancelled) afterRefresh(data)
    if (failure != null) throw failure
}
