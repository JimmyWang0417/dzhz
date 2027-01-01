package com.xjtu.toolbox.mobile

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive

internal class KtorLaunchIntent(
    val shared: Boolean,
    val text: String,
    val generation: Long,
    val images: List<ByteArray> = emptyList(),
)

/** 只有根窗口读取平台队列。换号时只替换处理者，避免旧页面取消挂起的读取时吞掉新账号的分享。 */
internal class KtorLaunchReceiver(
    private val next: suspend () -> KtorLaunchIntent,
    private val generation: () -> Long,
) {
    private class Target(
        val current: () -> Boolean,
        val deliver: suspend (KtorLaunchIntent, () -> Boolean) -> Unit,
    )

    private val target = MutableStateFlow<Target?>(null)

    fun bind(
        current: () -> Boolean,
        deliver: suspend (KtorLaunchIntent, () -> Boolean) -> Unit,
    ): () -> Unit {
        val owner = Target(current, deliver)
        target.value = owner
        return { target.compareAndSet(owner, null) }
    }

    suspend fun collect() {
        val context = currentCoroutineContext()
        val active = target.filterNotNull()
        while (context.isActive) {
            active.first { it.current() } // 首次恢复完成才有可用的账号代次
            val intent = next()
            if (intent.generation != generation()) continue
            val owner = active.first { it.current() }
            fun valid() = context.isActive && target.value === owner &&
                owner.current() && intent.generation == generation()
            if (!valid()) continue
            try {
                owner.deliver(intent, ::valid)
            } catch (cancel: CancellationException) {
                // 保存图片时换号会取消本次交接；根窗口被取消时仍立即退出。
                context.ensureActive()
                if (valid()) throw cancel
            }
        }
    }
}
