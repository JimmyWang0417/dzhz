package com.xjtu.toolbox.web

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.core.net.ApiMode
import com.xjtu.toolbox.core.net.CampusAccountsApi
import com.xjtu.toolbox.core.net.CampusApi
import com.xjtu.toolbox.demo.AccountPageScope
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.schedule.CustomCourse
import com.xjtu.toolbox.schedule.ScheduleHost
import io.github.dzhz.ui.controls.TextLink
import com.xjtu.toolbox.util.Sha256
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** localStorage 已按源隔离。再区分同源的两种后端和账号，显示名不作 Serve 的存储键。 */
internal data class WebScheduleOwner(val key: String, val label: String)

internal suspend fun readScheduleOwner(client: HttpClient, mode: ApiMode): WebScheduleOwner? {
    return when (mode) {
        ApiMode.SERVE -> {
            val snapshot = CampusAccountsApi(client, API_BASE, mode).accounts()
            if (!snapshot.authenticated) return null
            val active = snapshot.accounts.singleOrNull { it.active } ?: return null
            val key = snapshot.activeScheduleKey ?: return null
            WebScheduleOwner("web:serve:$key", "Serve 账号 ${active.id}")
        }
        ApiMode.CAMPUS_API -> {
            val status = CampusApi(client, API_BASE, mode).status()
            val user = status.username?.trim()?.takeIf { it.isNotEmpty() && status.authenticated } ?: return null
            WebScheduleOwner("web:campus:$user", "campus-api 账号 ****${user.takeLast(4)}")
        }
    }
}

private const val SCHEDULE_OWNER_KEY = "web_schedule_owner"

/** 天气面板只读缓存，不认领或清空其他账号的课表。 */
internal fun ownsScheduleCache(
    owner: WebScheduleOwner,
    cache: KeyValueStore = keyValueStore(WebScheduleHost.SCHEDULE_CACHE_STORE),
): Boolean = cache.getString(SCHEDULE_OWNER_KEY) == Sha256.hex(owner.key)

/** 学校课表缓存仍与首页共用。其他设备切号不会触发本地清缓存，要在挂载新账号前补查。 */
private fun bindScheduleCache(owner: WebScheduleOwner) {
    val cache = keyValueStore(WebScheduleHost.SCHEDULE_CACHE_STORE)
    val next = Sha256.hex(owner.key)
    val previous = cache.getString(SCHEDULE_OWNER_KEY)
    if (previous == next) return
    if (previous != null) cache.clear()
    cache.putString(SCHEDULE_OWNER_KEY, next)
}

/** 直接打开日程或刷新也要确认账号，不能依赖用户先进入账号管理页。 */
@Composable
internal fun WebSchedulePage(
    client: HttpClient,
    mode: ApiMode,
    authorized: Boolean,
    demo: DemoScheduleHost?,
    content: @Composable ColumnScope.(ScheduleHost) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        if (demo != null) {
            content(demo)
            return@Column
        }
        WebScheduleGapNote(mode)
        var attempt by remember { mutableIntStateOf(0) }
        val generation = serveIdentityGeneration
        val revision = attempt
        key(client, mode, authorized, generation, revision) {
            var owner by remember { mutableStateOf<WebScheduleOwner?>(null) }
            var loading by remember { mutableStateOf(true) }
            fun current() = revision == attempt && generation == serveIdentityGeneration
            LaunchedEffect(Unit) {
                val resolved = if (mode == ApiMode.SERVE && !authorized) null else {
                    resolveScheduleOwner { readScheduleOwner(client, mode) }
                }
                if (current()) {
                    owner = runCatching { resolved?.also(::bindScheduleCache) }.getOrNull()
                    loading = false
                }
            }
            val active = owner
            val host = remember(active, loading) {
                WebScheduleHost(client, mode, active, cacheOnly = loading) { fresh ->
                    if (current()) {
                        owner = runCatching { fresh?.also(::bindScheduleCache) }.getOrNull()
                        showBriefMessage("日程账号已变化或无法确认，已停止原操作")
                    }
                }
            }
            val scope = rememberCoroutineScope()
            fun reset() {
                host.access.close()
                attempt++
            }
            DisposableEffect(host) {
                var checking: Job? = null
                val stop = watchScheduleTabs { changed ->
                    // 明确切号立即撤下旧页面。普通切回窗口只复核，账号没变保留正在编辑的草稿。
                    if (changed || active == null) reset()
                    else if (checking?.isActive != true) checking = scope.launch { host.access.verify() }
                }
                onDispose {
                    unwatchScheduleTabs(stop)
                    checking?.cancel()
                    host.access.close()
                }
            }
            if (active == null) {
                WebGapNote(
                    if (loading) "正在确认日程账号，暂时只显示缓存课表…"
                    else "暂时无法确认账号，已隐藏自建日程。请确认已登录并使用新版服务器。",
                )
                TextLink(text = "重试", onClick = { reset() })
            } else {
                UnassignedCourses(host, active)
            }
            // 加载期间也挂载课表。每次身份确认或失效都销毁旧的 ViewModel 和自建日程订阅。
            AccountPageScope(host, demo = false) { content(host) }
        }
    }
}

@Composable
private fun UnassignedCourses(
    host: WebScheduleHost,
    owner: WebScheduleOwner,
) {
    val scope = rememberCoroutineScope()
    var pending by remember(host) { mutableStateOf(emptyList<CustomCourse>()) }
    var busy by remember(host) { mutableStateOf(false) }
    LaunchedEffect(host) {
        try {
            pending = host.unassignedCourses()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            showBriefMessage("旧日程读取失败，未更改归属")
        }
    }
    if (pending.isEmpty()) return
    WebGapNote("此浏览器有 ${pending.size} 条旧版自建日程未分配账号。确认都属于你后，可将所有学期的这些日程归入${owner.label}。暂不归入会保留原数据。请先刷新其他标签页，旧版后续编辑不会同步到新版。")
    Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        TextLink(text = "暂不归入", enabled = !busy, onClick = { pending = emptyList() })
        TextLink(text = "归入当前账号", enabled = !busy, onClick = {
            busy = true
            scope.launch {
                try {
                    host.claimCourses(owner, pending)
                    pending = emptyList()
                    showBriefMessage("已将旧日程归入当前账号")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    showBriefMessage("归属未更改，请刷新后核对账号和日程")
                } finally {
                    busy = false
                }
            }
        })
    }
}
