package com.xjtu.toolbox.nav

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.xjtu.toolbox.util.singletonState
import kotlin.concurrent.Volatile
import kotlin.time.Clock

/** 壳接的「去小岱设置页」口子：先 [AgentSettingsRequest.request] 再按各端的导航模型过去；没接的端读到 null。 */
val LocalOpenAgentSettings = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * 「进小岱页后直接打开它的设置页」的一次性请求（小贴士里讲主动提醒、换形象的那几条，和小岱卡未配置提示的跳转用）。
 * 小岱页没有单独的路由：先 [request] 再导航到 [AppRoute.Agent]，小岱页可见时 [consume]。
 * 导航可能被打断（浮层被顺手关掉、路由没成）：挂着的请求过了宽限期就在 [consume] 里作废，
 * 不让之后某次路过小岱页意外弹设置。
 */
object AgentSettingsRequest {
    @Volatile
    private var pending = false

    @Volatile
    private var requestedAt = 0L

    /** 导航（含大半屏浮层）应当秒级到达，超过就算这次导航没成。 */
    private const val GRACE_MS = 15_000L

    var generation by singletonState { mutableIntStateOf(0) }
        private set

    fun request() {
        pending = true
        requestedAt = Clock.System.now().toEpochMilliseconds()
        generation++
    }

    fun consume(): Boolean {
        val hit = pending && Clock.System.now().toEpochMilliseconds() - requestedAt <= GRACE_MS
        pending = false
        return hit
    }
}
