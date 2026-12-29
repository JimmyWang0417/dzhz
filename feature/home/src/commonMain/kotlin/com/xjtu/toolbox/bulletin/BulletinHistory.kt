package com.xjtu.toolbox.bulletin

import androidx.compose.foundation.layout.padding
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.EmptyState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.page.LocalPageVisible
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.rememberReportedScrollState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.Instant

internal fun Bulletin.supportsHistoryVersion(code: Int?) =
    code != null || targetVersionCode == null || !targetVersion.isNullOrBlank()

/** 历史列表不读首页关闭状态，允许回看已到期公告，但仍尊重撤回、发布时间与版本范围。 */
internal fun bulletinHistory(
    items: List<Bulletin>,
    version: String,
    versionCode: Int? = null,
    now: Instant = Clock.System.now(),
): List<Bulletin> = items.asSequence()
    .filter { it.supportsHistoryVersion(versionCode) && !it.isPoll && !it.synthesized && BulletinRules.isActive(it.copy(endsAt = null), now, version, versionCode) }
    .distinctBy { it.id }
    .sortedByDescending { it.startsAt }
    .toList()

internal fun List<Bulletin>.forHistoryHost(hasUpdater: Boolean): List<Bulletin> =
    if (hasUpdater) this else filterNot {
        it.requiresUpdater() || !it.forceBelow.isNullOrBlank()
    }

class BulletinHistorySource(
    val version: String,
    val versionCode: Int? = null,
    private val hasUpdater: Boolean = true,
    private val updates: MobileUpdates? = null,
    private val commit: (() -> Unit) -> Unit = { it() },
    private val fetch: suspend () -> String?,
) {
    internal val updateStatus get() = updates?.status

    private fun project(history: List<Bulletin>, feed: List<Bulletin>): List<Bulletin> {
        val policy = updates ?: return history.forHistoryHost(hasUpdater)
        val live = feed.associateBy { it.id }
        return history.mapNotNull { policy.historical(it, live[it.id]) }
    }

    suspend fun cached(): List<Bulletin> = withContext(Dispatchers.Default) {
        val store = BulletinStore()
        var rows = emptyList<Bulletin>()
        commit {
            if (updates?.isCurrent() != false) {
                rows = project(store.cachedHistory(version, versionCode), store.peekCached())
            }
        }
        rows
    }

    suspend fun refresh(): List<Bulletin>? {
        if (updates?.isCurrent() == false) return null
        updates?.check(onlyIfUnchecked = true)
        if (updates?.isCurrent() == false) return null
        val result = BulletinStore().refreshFeed(version, versionCode, commit = { write ->
            commit { if (updates?.isCurrent() != false) write() }
        }, fetch = fetch) ?: return null
        return project(result.history, result.items)
    }
}

@Composable
internal fun BulletinHistoryScreen(source: BulletinHistorySource, onBack: () -> Unit, onRoute: (AppRoute) -> Unit) {
    val scroll = rememberGlassTopAppBarScrollBehavior()
    val store = remember { BulletinStore() }
    val dismissed = remember { store.dismissedIds + store.ackedIds }
    var rows by remember(source) { mutableStateOf(emptyList<Bulletin>()) }
    val channel = source.updateStatus?.collectAsState()?.value
    val notices = remember(rows, channel) {
        if (channel == null || channel is MobileUpdateStatus.Available) rows
        else rows.filterNot { it.requiresUpdater() }
    }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(source, attempt) {
        loading = true
        try {
            rows = source.cached()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // 仍可尝试联网读取。
        }
        val fresh = try {
            source.refresh()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        if (fresh != null) rows = fresh
        failed = fresh == null
        loading = false
    }
    var now by remember { mutableStateOf(Clock.System.now()) }
    LaunchedEffect(notices, attempt) {
        while (true) {
            now = Clock.System.now()
            val next = notices.mapNotNull { it.endsAt }.filter { it > now }.minOrNull() ?: break
            delay(next - now)
        }
    }
    val strings = HomeStrings.current
    val common = CommonStrings.current
    BackHandler(enabled = LocalPageVisible.current.value, onBack = onBack)
    PageScaffold(title = strings.bulletinHistoryTitle, onBack = onBack, scrollBehavior = scroll) { page ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberReportedScrollState(scroll))) {
            Spacer(Modifier.height(page.top))
            when {
                notices.isEmpty() && loading -> LoadingState(strings.bulletinHistoryLoading)
                notices.isEmpty() && failed -> ErrorState(strings.bulletinHistoryLoadFailed, onRetry = { attempt++ })
                notices.isEmpty() -> EmptyState(strings.bulletinHistoryEmpty)
                failed -> NoticeBar(strings.bulletinHistoryStaleFallback, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), tone = NoticeTone.Warning, trailing = { PillButton(common.retry, { attempt++ }, small = true) })
            }
            if (notices.isNotEmpty()) SettingsCard {
                notices.forEach { notice ->
                    ArrowPreference(
                        title = notice.title,
                        summary = when {
                            notice.isClosedAt(now) -> strings.bulletinStatusExpired
                            notice.id in dismissed -> strings.bulletinStatusDismissed
                            else -> null
                        },
                        onClick = { onRoute(AppRoute.NoticeDetail.of(notice)) },
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
