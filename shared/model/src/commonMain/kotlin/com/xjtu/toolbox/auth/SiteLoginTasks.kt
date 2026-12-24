package com.xjtu.toolbox.auth

import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.StateFlow

/** 门禁可以离开后再进入。一次登录归账号会话，页面仅等待，不拥有它。 */
class SiteLoginTasks<T : Any>(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    private val running = mutableMapOf<Triple<String, Long, LoginType>, Deferred<T>>()

    fun start(
        type: LoginType,
        account: () -> String,
        epoch: () -> Long,
        waiting: () -> StateFlow<Boolean>,
        timeout: (String) -> T,
        login: suspend (String, Long) -> T,
    ): Deferred<T> = synchronizedBlock(running) {
        val id = account()
        val generation = epoch()
        val key = Triple(id, generation, type)
        val paused = waiting()
        running[key]?.takeIf { it.isActive } ?: scope.async {
            withTimeoutPausedWhile(60_000L, paused) { login(id, generation) }
                ?: timeout("${type.label}连接超时")
        }.also { running[key] = it }
    }

    fun clear(detach: () -> Unit = {}) = synchronizedBlock(running) {
        detach()
        running.values.forEach { it.cancel() }
        running.clear()
    }
}
