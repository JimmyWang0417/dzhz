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
import com.xjtu.toolbox.schedule.KeyValueCustomCourseStore
import com.xjtu.toolbox.schedule.ScheduleHost
import io.github.dzhz.ui.controls.TextLink
import com.xjtu.toolbox.util.Sha256
import com.xjtu.toolbox.web.l10n.WebStrings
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
            WebScheduleOwner("web:serve:$key", WebStrings.current.scheduleOwnerServe(active.id))
        }
        ApiMode.CAMPUS_API -> {
            val status = CampusApi(client, API_BASE, mode).status()
            val user = status.username?.trim()?.takeIf { it.isNotEmpty() && status.authenticated } ?: return null
            WebScheduleOwner("web:campus:$user", WebStrings.current.scheduleOwnerCampus(user.takeLast(4)))
        }
    }
}

private const val SCHEDULE_OWNER_KEY = "web_schedule_owner"

/** 天气面板只读缓存，不认领或清空其他账号的课表。 */
internal fun ownsScheduleCache(
    owner: WebScheduleOwner,
    cache: KeyValueStore = keyValueStore(WebScheduleHost.SCHEDULE_CACHE_STORE),
): Boolean = cache.getString(SCHEDULE_OWNER_KEY) == Sha256.hex(owner.key)

/**
 * 首页用的自建日程：本机课表缓存归谁，就取谁的。首页展示的课表本来就是这份缓存，不为此联网确认身份；
 * 归属没记下时不给，免得把别人的日程混进来。
 */
internal suspend fun cachedOwnerCourses(
    termCode: String,
    cache: KeyValueStore = keyValueStore(WebScheduleHost.SCHEDULE_CACHE_STORE),
    courses: KeyValueStore = keyValueStore(WebScheduleHost.CUSTOM_COURSE_STORE),
): List<CustomCourse> {
    val owner = cache.getString(SCHEDULE_OWNER_KEY) ?: return emptyList()
    return KeyValueCustomCourseStore(WebCourseRowsStore(courses)).getByTerm(termCode) { it.isNotEmpty() && Sha256.hex(it) == owner }
}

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
            val strings = WebStrings.current
            val host = remember(active, loading) {
                WebScheduleHost(client, mode, active, cacheOnly = loading) { fresh ->
                    if (current()) {
                        owner = runCatching { fresh?.also(::bindScheduleCache) }.getOrNull()
                        showBriefMessage(WebStrings.current.scheduleOwnerChangedNotice)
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
                    if (loading) strings.scheduleOwnerLoading
                    else strings.scheduleOwnerUnavailable,
                )
                TextLink(text = strings.scheduleRetry, onClick = { reset() })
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
    val strings = WebStrings.current
    var pending by remember(host) { mutableStateOf(emptyList<CustomCourse>()) }
    var busy by remember(host) { mutableStateOf(false) }
    LaunchedEffect(host) {
        try {
            pending = host.unassignedCourses()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            showBriefMessage(WebStrings.current.scheduleUnassignedReadFailed)
        }
    }
    if (pending.isEmpty()) return
    WebGapNote(strings.scheduleUnassignedNote(pending.size, owner.label))
    Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        TextLink(text = strings.scheduleUnassignedSkip, enabled = !busy, onClick = { pending = emptyList() })
        TextLink(text = strings.scheduleUnassignedClaim, enabled = !busy, onClick = {
            busy = true
            scope.launch {
                try {
                    host.claimCourses(owner, pending)
                    pending = emptyList()
                    showBriefMessage(WebStrings.current.scheduleUnassignedClaimed)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    showBriefMessage(WebStrings.current.scheduleUnassignedClaimFailed)
                } finally {
                    busy = false
                }
            }
        })
    }
}
