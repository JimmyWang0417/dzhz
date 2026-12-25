package com.xjtu.toolbox.home

import androidx.compose.runtime.*
import com.xjtu.toolbox.nav.AppRoute
import kotlinx.coroutines.CancellationException

/** 下拉和详情返回共用一个串行消费者。下拉不因同一帧的返回事件而丢失。 */
class MobileHomeRefresh {
    data class Request(val seq: Long, val force: Boolean, val from: AppRoute?)

    private var sequence = 0L
    internal var pending by mutableStateOf<Request?>(null)
        private set
    var manualRevision by mutableLongStateOf(0L)
        private set
    var refreshing by mutableStateOf(false)
        private set

    fun request(force: Boolean, from: AppRoute? = null) {
        if (force && refreshing) return
        if (pending?.force == true) return
        if (force) {
            refreshing = true
            manualRevision++
        }
        pending = Request(++sequence, force, from)
    }

    internal suspend fun consume(request: Request, refresh: suspend (Request) -> Unit) {
        if (request != pending) return
        pending = null
        try {
            refresh(request)
        } finally {
            if (request.force) refreshing = false
        }
    }
}

@Composable
fun ConsumeHomeRefresh(
    requests: MobileHomeRefresh,
    onError: (Exception) -> Unit,
    refresh: suspend (MobileHomeRefresh.Request) -> Unit,
) {
    val run by rememberUpdatedState(refresh)
    val error by rememberUpdatedState(onError)
    LaunchedEffect(requests) {
        snapshotFlow { requests.pending }.collect { request ->
            if (request != null) try {
                requests.consume(request, run)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error(e)
            }
        }
    }
}

@Composable
fun RefreshHomeOnReturn(current: () -> AppRoute?, onReturn: (AppRoute) -> Unit) {
    val top by rememberUpdatedState(current)
    val returned by rememberUpdatedState(onReturn)
    LaunchedEffect(Unit) {
        var previous: AppRoute? = null
        snapshotFlow { top() }.collect { route ->
            val from = previous
            previous = route
            if (route == AppRoute.Main && from != null && from != AppRoute.Main) returned(from)
        }
    }
}
