package com.xjtu.toolbox.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.data.SiteUsageStore
import com.xjtu.toolbox.main.BarTab
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** 底栏按实际顺序探活，同站点只处理一次。 */
fun homeBarSites(bar: List<BarTab>): List<LoginType> = bar.mapNotNull { it.route?.loginType }.distinct()

/** 调用方绑定前台生命周期。退后台时取消，重新进入前台从完整周期开始。 */
suspend fun runHomeSessionKeepAlive(runOnce: suspend () -> Unit) {
    while (currentCoroutineContext().isActive) {
        delay(HomeSessionWarmup.FOREGROUND_INTERVAL_MS)
        runOnce()
    }
}

@Composable
fun BindMobileHomeSessionWarmup(
    epoch: Long,
    account: String,
    bar: List<BarTab>,
    usage: SiteUsageStore,
    lifecycle: Lifecycle,
    online: () -> Boolean?,
    canRefresh: () -> Boolean,
    probe: suspend (LoginType) -> Unit,
) {
    val connected by rememberUpdatedState(online)
    val ready by rememberUpdatedState(canRefresh)
    val checkSite by rememberUpdatedState(probe)
    suspend fun warm(sites: List<LoginType>) {
        if (sites.isEmpty() || connected() != true) return
        for (site in sites) {
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || !ready()) return
            try {
                checkSite(site)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                return
            }
        }
    }
    val barSites = remember(bar) { homeBarSites(bar) }
    LaunchedEffect(epoch, account, lifecycle, barSites) {
        if (barSites.isEmpty()) return@LaunchedEffect
        lifecycle.currentStateFlow.first { it == Lifecycle.State.DESTROYED || it.isAtLeast(Lifecycle.State.STARTED) }
        warm(barSites)
    }
    LaunchedEffect(epoch, account, lifecycle, usage) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            runHomeSessionKeepAlive {
                val keys = withContext(Dispatchers.Default) {
                    runCatching { usage.topSites(HomeSessionWarmup.SITE_COUNT) }.getOrDefault(emptyList())
                }
                warm(HomeSessionWarmup.rankedSites(keys))
            }
        }
    }
}
