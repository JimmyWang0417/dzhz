package com.xjtu.toolbox.auth

import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** 每个已提交会话独立接收默认网络事件。换网只安排只读探测，不持有账号锁或重放业务请求。 */
internal class CampusNetworkChanges(
    private val scope: CoroutineScope,
    private val sessionLock: Mutex,
    private val probe: suspend () -> Boolean?,
    private val apply: (Boolean) -> Unit,
    private val debounceMs: Long = 500L,
) {
    private val guard = Any()
    private var pending: Job? = null
    private var generation = 0L

    fun revision(): Long = synchronizedBlock(guard) { generation }

    // 普通请求也能探测。校验与写缓存须和换网串行，否则旧请求可能覆盖新网络的结论。
    fun commit(revision: Long, update: () -> Unit) = synchronizedBlock(guard) {
        if (generation == revision) update()
    }

    private fun stillCurrent(check: () -> Boolean): Boolean = try {
        check()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false // 偏好不可读，保留原路径。
    }

    fun changed(online: Boolean, isCurrent: () -> Boolean): Job? {
        val (previous, scheduled) = synchronizedBlock(guard) {
            val old = pending
            val revision = ++generation
            pending = if (!online) null else scope.launch {
                delay(debounceMs)
                if (!stillCurrent(isCurrent)) return@launch
                val onCampus = try {
                    probe() ?: return@launch
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return@launch
                }
                // 登录可能长时间占用会话锁（例如等待验证码），过时的结果不再落地。
                withTimeoutOrNull(CampusNetworkCheck.TIMEOUT_MS) {
                    sessionLock.withLock {
                        currentCoroutineContext().ensureActive()
                        if (stillCurrent(isCurrent)) commit(revision) { apply(onCampus) }
                    }
                }
            }
            old to pending
        }
        previous?.cancel()
        return scheduled
    }
}

internal fun followsChangedRoute(type: LoginType, allSites: Boolean, viaVpn: Boolean, onCampus: Boolean): Boolean =
    type != LoginType.LIBRARY && type != LoginType.VENUE &&
        followsCampusNetwork(type.followsNetworkByDefault, allSites) && viaVpn == onCampus

internal data class CampusVerdict(val onCampus: Boolean, val checkedAt: Long, val revision: Long)

/** 目录查询只更新展示缓存。换网后重新登录所需的路径提示独立保留。 */
internal class CampusVerdicts {
    private val guard = Any()
    private var latest: CampusVerdict? = null
    private var route: CampusVerdict? = null

    fun read(afterSwitchOnly: Boolean): CampusVerdict? = synchronizedBlock(guard) {
        if (afterSwitchOnly) route else latest
    }

    fun switched(value: CampusVerdict) = synchronizedBlock(guard) {
        latest = value
        route = value
    }

    fun probed(previous: CampusVerdict?, result: CampusVerdict?) = synchronizedBlock(guard) {
        if (latest === previous) latest = result
    }

    fun failed(viaVpn: Boolean) = synchronizedBlock(guard) {
        if (route?.onCampus == !viaVpn) {
            if (latest === route) latest = null
            route = null
        }
    }

    fun clear() = synchronizedBlock(guard) {
        latest = null
        route = null
    }
}
