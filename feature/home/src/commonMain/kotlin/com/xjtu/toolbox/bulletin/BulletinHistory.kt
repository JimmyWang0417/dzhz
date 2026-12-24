package com.xjtu.toolbox.bulletin

import com.xjtu.toolbox.ui.components.LoadingState
import com.xjtu.toolbox.ui.components.ErrorState
import com.xjtu.toolbox.ui.components.EmptyState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.components.LocalPageVisible
import com.xjtu.toolbox.ui.components.SmallTitle
import com.xjtu.toolbox.ui.glass.PageScaffold
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.glass.rememberReportedScrollState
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

class BulletinHistorySource(
    val version: String,
    val versionCode: Int? = null,
    private val fetch: suspend () -> String?,
) {
    suspend fun cached(): List<Bulletin> = withContext(Dispatchers.Default) {
        BulletinStore().cachedHistory(version, versionCode)
    }

    suspend fun refresh(): List<Bulletin>? = BulletinStore().refreshFeed(version, versionCode, fetch)?.history
}

@Composable
internal fun BulletinHistoryScreen(source: BulletinHistorySource, onBack: () -> Unit, onRoute: (AppRoute) -> Unit) {
    val scroll = rememberCouiTopAppBarScrollBehavior()
    val store = remember { BulletinStore() }
    val dismissed = remember { store.dismissedIds + store.ackedIds }
    var notices by remember { mutableStateOf(emptyList<Bulletin>()) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(source, attempt) {
        loading = true
        try {
            notices = source.cached()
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
        if (fresh != null) notices = fresh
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
    BackHandler(enabled = LocalPageVisible.current.value, onBack = onBack)
    PageScaffold(title = "历史通知", onBack = onBack, scrollBehavior = scroll) { page ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberReportedScrollState(scroll))) {
            Spacer(Modifier.height(page.top))
            when {
                notices.isEmpty() && loading -> LoadingState("正在更新通知…")
                notices.isEmpty() && failed -> ErrorState("通知没更新成功，检查网络后重试", onRetry = { attempt++ })
                notices.isEmpty() -> EmptyState("暂无可回看的通知")
                loading -> SmallTitle("正在更新通知…")
                failed -> CouiSettingsCard {
                    ArrowPreference(
                        title = "更新失败，点击重试",
                        summary = "当前显示本地缓存",
                        onClick = { attempt++ },
                    )
                }
                else -> SmallTitle("本机收到的站内公告，含历史版本和已关闭的通知")
            }
            if (notices.isNotEmpty()) CouiSettingsCard {
                notices.forEach { notice ->
                    ArrowPreference(
                        title = notice.title,
                        summary = when {
                            notice.isClosedAt(now) -> "已过期"
                            notice.id in dismissed -> "已关闭"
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
