package com.xjtu.toolbox.lms

import com.xjtu.toolbox.ui.components.LoadingState
import com.xjtu.toolbox.ui.components.ErrorState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.AppChipTabRow
import com.xjtu.toolbox.ui.glass.PageScaffold
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.glass.tabContentPadding
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val TAG = "LmsMessages"

/** 学堂消息列表多久算旧：再进页时超过它就重拉第一页。 */
private val STALE_AFTER = kotlin.time.Duration.parse("2m")

/** 学校公告与学堂消息，跟着 [LmsPageCache] 走。消息按条数、两种公告各按页往下翻。 */
internal class LmsMessagesState(private val filterCompletedLms: () -> Boolean = { false }) {
    private var filtering = false
    private val hiddenUnreadIds = mutableSetOf<String>()

    var notifications by mutableStateOf<List<LmsNotification>?>(null)
    // offset 按服务端已返回的条数推进。新消息插入会让相邻页重叠，去重后的行数不能当游标。
    var notificationOffset by mutableIntStateOf(0)
        private set
    var notificationsEnd by mutableStateOf(false)
    /** 两种公告分开记：一路没拉下来，另一路照常显示，失败那路留着旧数据。 */
    var orgBulletins by mutableStateOf<List<LmsBulletin>?>(null)
    var courseBulletins by mutableStateOf<List<LmsBulletin>?>(null)
    private var orgPage = 0
    private var coursePage = 0
    var orgEnd by mutableStateOf(false)
    var courseEnd by mutableStateOf(false)
    var bulletinError by mutableStateOf<String?>(null)
    var loadingMore by mutableStateOf(false)
    var moreError by mutableStateOf<String?>(null)
    var unreadNotifications by mutableStateOf(0)
    /** 当前看的栏：放这里而不是页内 remember，点进公告再返回还停在原来那一栏。 */
    var tab by mutableStateOf(MessagesTab.Notifications)
    /** 未读公告：全校公告记负 id 以免和课程公告撞号（两张表）。 */
    var unreadBulletins by mutableStateOf<Set<Int>>(emptySet())
    /**
     * 最近点开的那条消息：只有它挂一镜到底的键。同一个作业、同一条公告常有好几条消息（开始提交、快截止……），
     * 都挂上就是同键的几块一起飞；放这里而不是页内 remember，从详情返回时它还在，能飞回原处。
     */
    var openedNotification by mutableStateOf<String?>(null)

    val unreadTotal: Int get() = unreadNotifications + unreadBulletins.size

    /**
     * 整页重拉的代数：[refresh] 一开始就加一，翻页拿回来时代数变了就丢掉那一页。
     * 不丢的话，重拉把页码归零后，在途的「下一页」会按旧页码接上去，同一页公告追加两遍，
     * 列表键 `b_<id>` 重复，LazyColumn 直接抛异常（从公告详情返回时最容易撞上）。
     */
    private var generation = 0

    /** 两种公告按发布时间新到旧合并（同一条只留一份）；两路都还没拉到时为 null。只在两路变了时重算。 */
    private val mergedBulletins by derivedStateOf {
        if (orgBulletins == null && courseBulletins == null) null
        else (orgBulletins.orEmpty() + courseBulletins.orEmpty())
            .distinctBy { it.unreadKey() }
            .sortedByDescending { it.createdAt }
    }
    val bulletins: List<LmsBulletin>? get() = mergedBulletins

    val bulletinsEnd: Boolean get() = orgEnd && courseEnd

    /** 通知可能早于已加载的公告页。两张表的 id 会重复，必须同时核对课程。 */
    suspend fun resolveBulletin(source: LmsSource, n: LmsNotification): LmsBulletin? {
        val id = n.bulletinId?.takeIf { it > 0 } ?: return null
        fun matches(b: LmsBulletin) = b.id == id && b.courseId == n.courseId
        return bulletins?.firstOrNull(::matches) ?: source.bulletinDetail(id, n.courseId)?.takeIf(::matches)
    }

    fun isUnread(b: LmsBulletin) = b.unreadKey() in unreadBulletins

    /**
     * 这条消息点开后落到的详情页上，信息卡用的一镜到底键；落不到详情（只到课程）为 null。
     * 判断与 LmsScreen 打开消息时一致：公告在已拉到的公告里 → 公告详情，否则有活动 → 活动详情。
     */
    fun sharedKeyOf(n: LmsNotification): String? {
        val bulletin = n.bulletinId?.let { id -> bulletins?.firstOrNull { it.id == id && it.courseId == n.courseId } }
        return if (bulletin != null) bulletinCardKey(bulletin) else n.activityId?.let(::activityCardKey)
    }

    private suspend fun completed(source: LmsSource, rows: List<LmsNotification>, gen: Int) =
        completedLmsHomework(rows, isCurrent = { gen == generation }, lookup = source::completedHomework)

    /** 翻页与结束条件只看原始条数。未读数按消息 id 去重，重叠页只扣一次。 */
    private fun applyNotifications(rows: List<LmsNotification>, done: Set<Pair<Int, Int>>, append: Boolean) {
        val previous = if (append) notifications.orEmpty() else emptyList()
        if (!append) {
            hiddenUnreadIds.clear()
            notificationOffset = 0
        }
        val merged = (previous + rows).distinctBy { it.id }
        if (!filtering) {
            notifications = merged
        } else {
            // 重叠页中已在别处读过的消息不再占服务端未读数，也不应被加回本地角标。
            for (row in rows) if (!row.unread) hiddenUnreadIds.remove(row.id)
            val before = hiddenUnreadIds.size
            val (hidden, visible) = merged.partition { it.isCompletedDeadline(done) }
            for (row in hidden) if (row.unread) hiddenUnreadIds.add(row.id)
            for (row in rows) {
                if (!row.unread || !row.isCompletedDeadline(done)) hiddenUnreadIds.remove(row.id)
            }
            if (append) unreadNotifications = (unreadNotifications + before - hiddenUnreadIds.size).coerceAtLeast(0)
            notifications = visible
        }
        notificationOffset += rows.size
        notificationsEnd = rows.size < LMS_MESSAGE_PAGE_SIZE
    }

    suspend fun refreshUnread(source: LmsSource, preview: Boolean = true) = coroutineScope {
        val gen = generation
        val n = async { attempt { source.unreadNotificationCount() }.getOrNull() }
        val org = async { attempt { source.unreadBulletinIds(org = true) }.getOrNull() }
        val course = async { attempt { source.unreadBulletinIds(org = false) }.getOrNull() }
        val count = n.await()
        // 课程页首次显示入口时没有消息缓存，只检查第一页，不能为一个角标扫完整个收件箱。
        val hidden = when {
            count == null || count <= 0 || !filterCompletedLms() -> 0
            !preview -> hiddenUnreadIds.size
            else -> {
                val rows = attempt { source.notifications() }.getOrNull().orEmpty().distinctBy { it.id }
                val done = completed(source, rows, gen)
                rows.count { it.unread && it.isCompletedDeadline(done) }
            }
        }
        val o = org.await()
        val c = course.await()
        if (gen != generation) return@coroutineScope
        if (count != null) unreadNotifications = (count - hidden).coerceAtLeast(0)
        if (o != null && c != null) unreadBulletins = o.mapTo(HashSet()) { -it } + c
    }

    /** 从头拉消息和两种公告的第一页；消息拉不下来才算整页失败。 */
    suspend fun refresh(source: LmsSource) {
        refreshing++
        try {
            refreshOnce(source)
            refreshedAt = kotlin.time.TimeSource.Monotonic.markNow()
        } finally {
            refreshing--
        }
    }

    /** 上次整页拉到的时刻；null = 还没拉成过。 */
    private var refreshedAt: kotlin.time.TimeSource.Monotonic.ValueTimeMark? = null

    /** 进页时要不要重拉：没拉过、有没看的新消息、或者离上次拉已经有一会儿了。 */
    fun needsRefresh(): Boolean {
        val at = refreshedAt ?: return true
        // 可能刚从学堂提交页回来，原通知的未读状态和服务器时间都不会反映提交动作。
        return filtering || filterCompletedLms() || notifications == null || unreadNotifications > 0 || at.elapsedNow() > STALE_AFTER
    }

    /** 正在整页重拉的轮数；期间不翻页（翻页按的是马上要被归零的旧页码）。 */
    private var refreshing by mutableIntStateOf(0)
    val canPage get() = refreshing == 0

    private suspend fun refreshOnce(source: LmsSource) = coroutineScope {
        val gen = ++generation
        val filter = filterCompletedLms()
        if (filter != filtering) {
            notifications = null
            hiddenUnreadIds.clear()
        }
        val n = async { source.notifications() }
        val org = async { attempt { source.orgBulletins(1) } }
        val course = async { attempt { source.allCourseBulletins(1) } }
        val list = n.await()
        val done = if (filter) completed(source, list, gen) else emptySet()
        // 又来了一轮重拉：这一轮作废，别拿旧结果盖新的
        if (gen != generation) return@coroutineScope
        // 消息先上屏，不等公告
        moreError = null
        filtering = filter
        applyNotifications(list, done, append = false)
        val orgResult = org.await()
        val courseResult = course.await()
        if (gen != generation) return@coroutineScope
        // 页码归零与第一页落地放在同一处（中间不挂起），在途翻页回来时代数已变、会被丢掉
        orgPage = 0
        coursePage = 0
        orgEnd = false
        courseEnd = false
        applyBulletins(orgResult, courseResult)
        refreshUnread(source, preview = false)
    }

    /** 往下翻一页：消息接着已有条数取；公告两路各取下一页（没拉到过的那路从第一页重试）。 */
    suspend fun loadMore(source: LmsSource, tab: MessagesTab) {
        if (loadingMore || refreshing > 0) return
        loadingMore = true
        moreError = null
        val gen = generation
        try {
            when (tab) {
                MessagesTab.Notifications -> if (!notificationsEnd) {
                    val next = source.notifications(notificationOffset)
                    val done = if (filtering) completed(source, next, gen) else emptySet()
                    if (gen != generation) return
                    applyNotifications(next, done, append = true)
                }
                MessagesTab.Bulletins -> coroutineScope {
                    val org = if (orgEnd) null else async { attempt { source.orgBulletins(orgPage + 1) } }
                    val course = if (courseEnd) null else async { attempt { source.allCourseBulletins(coursePage + 1) } }
                    val orgResult = org?.await()
                    val courseResult = course?.await()
                    if (gen == generation) applyBulletins(orgResult, courseResult)
                }
            }
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (gen != generation) return
            Log.w(TAG, "load more messages failed", e)
            moreError = com.xjtu.toolbox.error.FriendlyError.of(e, "加载更多学堂消息")
        } finally {
            loadingMore = false
        }
    }

    private fun applyBulletins(org: Result<List<LmsBulletin>>?, course: Result<List<LmsBulletin>>?) {
        // 翻页期间学校发了新公告，整页会往后挪一条，下一页的头一条就是上一页的尾巴：按 id 去重
        org?.onSuccess {
            orgPage += 1
            orgBulletins = (if (orgPage == 1) it else orgBulletins.orEmpty() + it).distinctBy { b -> b.id }
            orgEnd = it.size < LMS_MESSAGE_PAGE_SIZE
        }
        course?.onSuccess {
            coursePage += 1
            courseBulletins = (if (coursePage == 1) it else courseBulletins.orEmpty() + it).distinctBy { b -> b.id }
            courseEnd = it.size < LMS_MESSAGE_PAGE_SIZE
        }
        bulletinError = (org?.exceptionOrNull() ?: course?.exceptionOrNull())?.let {
            Log.w(TAG, "load bulletins failed", it)
            com.xjtu.toolbox.error.FriendlyError.of(it, "加载公告")
        }
    }

    // 学校接口按类型批量确认，无法只标记某次通知展示的几条。通知直达时保持未读。
    suspend fun acknowledgeList(source: LmsSource, fresh: Boolean, fromReminder: Boolean) {
        if (fromReminder || !fresh || tab != MessagesTab.Notifications || unreadNotifications <= 0 || notifications == null) return
        val gen = generation
        if (filtering || filterCompletedLms()) {
            // 同类型的截止消息可能在尚未翻到的页，不能用全量确认顺带标掉。
            fun canMark(n: LmsNotification) = n.unread && n.type != "homework_expiring"
            if (notifications.orEmpty().none(::canMark)) return
            if (!attempt { source.markNonDeadlineNotificationsRead() }.getOrDefault(false)) return
            val count = attempt { source.unreadNotificationCount() }.getOrNull()
            if (gen != generation) return
            val rows = notifications.orEmpty()
            unreadNotifications = (count?.minus(hiddenUnreadIds.size)
                ?: (unreadNotifications - rows.count(::canMark))).coerceAtLeast(0)
            notifications = rows.map { if (canMark(it)) it.copy(unread = false) else it }
        } else if (attempt { source.markNotificationsRead() }.getOrDefault(false) && gen == generation) {
            markNotificationsReadLocally()
        }
    }

    /** 已读同步成功后，本地的未读数和每行的未读点一起清掉。 */
    fun markNotificationsReadLocally() {
        unreadNotifications = 0
        notifications = notifications?.map { if (it.unread) it.copy(unread = false) else it }
    }
}

/** 失败收成 [Result]，取消照常往上抛。 */
private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: kotlin.coroutines.cancellation.CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

private fun LmsBulletin.unreadKey() = if (courseId == 0) -id else id

/** 课程列表顶上的入口：一行说清有几条没看。 */
@Composable
internal fun MessagesEntryCard(unread: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MiuixTheme.colorScheme
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(AppCardColor)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(cs.primary.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Notifications, null, Modifier.size(20.dp), tint = cs.primary)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("学堂消息与公告", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = cs.onSurface)
            Text(
                if (unread > 0) "$unread 条未读" else "作业、测试、讨论提醒和学校公告",
                fontSize = 13.sp,
                color = if (unread > 0) cs.primary else cs.onSurfaceVariantSummary,
            )
        }
        if (unread > 0) {
            Box(Modifier.clip(CircleShape).background(cs.error).padding(horizontal = 7.dp, vertical = 2.dp)) {
                Text(if (unread > 99) "99+" else "$unread", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = cs.onError)
            }
            Spacer(Modifier.width(6.dp))
        }
        Icon(Icons.Default.ChevronRight, null, Modifier.size(20.dp), tint = cs.onSurfaceVariantSummary)
    }
}

internal enum class MessagesTab(val title: String) { Notifications("消息"), Bulletins("公告") }

/**
 * 学堂消息与公告。消息照新站分组的类型取；仅在应用内主动进入消息栏时批量确认已读。
 * 公告点开时才单条标已读，后台拉取不标。
 */
@Composable
internal fun LmsMessagesPage(
    source: LmsSource,
    state: LmsMessagesState,
    fromReminder: Boolean,
    onBack: () -> Unit,
    onOpenBulletin: (LmsBulletin) -> Unit,
    onOpenNotification: (LmsNotification) -> Unit,
    onInitialLoadResolved: () -> Unit = {},
) {
    val tab = state.tab
    var loading by remember { mutableStateOf(state.notifications == null) }
    var error by remember { mutableStateOf<String?>(null) }
    /** 这次进页后列表拉到过最新的：没拉到之前不标已读，免得把用户还没看见的新消息标掉。 */
    var fresh by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf<Job?>(null) }
    fun openNotification(n: LmsNotification) {
        opening?.cancel()
        state.openedNotification = n.id
        if (n.bulletinId == null) {
            if (n.courseId > 0) onOpenNotification(n)
            else if (LmsNotificationGroups.of(n.type) == LmsNotificationGroups.BULLETIN) state.tab = MessagesTab.Bulletins
            return
        }
        opening = scope.launch {
            val detail = try {
                state.resolveBulletin(source, n)
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "load bulletin failed", e)
                null
            }
            ensureActive()
            if (detail != null) onOpenBulletin(detail) else {
                com.xjtu.toolbox.platform.showBriefMessage("未能打开这条公告，请在公告列表中查找")
                state.tab = MessagesTab.Bulletins
            }
        }
    }
    fun load() = scope.launch {
        loading = true
        error = null
        try {
            state.refresh(source)
            fresh = true
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "load messages failed", e)
            error = com.xjtu.toolbox.error.FriendlyError.of(e, "加载学堂消息")
        } finally {
            loading = false
        }
    }
    // 默认复用缓存。打开过滤后返回时重新核对作业状态，重拉期间暂停翻页。
    LaunchedEffect(Unit) { if (state.needsRefresh()) load() else fresh = true }
    LaunchedEffect(fresh, state.notifications) {
        if (fresh && state.notifications != null) onInitialLoadResolved()
    }
    LaunchedEffect(tab, state.notifications, state.unreadNotifications, fresh, fromReminder) {
        state.acknowledgeList(source, fresh, fromReminder)
    }

    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    PageScaffold(title = "学堂消息", onBack = onBack, scrollBehavior = scrollBehavior) { page ->
        Box(Modifier.fillMaxSize()) {
            when {
                loading && state.notifications == null -> LoadingState("加载学堂消息…", modifier = Modifier.align(Alignment.Center))
                error != null && state.notifications == null -> ErrorState(error!!, onRetry = { load() }, modifier = Modifier.align(Alignment.Center))
                // 位置按栏分别记：从公告详情返回落回原处（见 ScrollMemory）
                else -> LazyColumn(
                    Modifier.fillMaxSize(),
                    state = com.xjtu.toolbox.ui.components.rememberRetainedLazyListState("lms_messages_${tab.name}"),
                    contentPadding = tabContentPadding(PaddingValues(start = 16.dp, end = 16.dp, top = page.top + 4.dp, bottom = 16.dp)),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "tabs") {
                        AppChipTabRow(
                            options = MessagesTab.entries,
                            selected = tab,
                            onSelect = {
                                opening?.cancel()
                                state.tab = it
                            },
                            label = { t ->
                                val n = if (t == MessagesTab.Notifications) state.unreadNotifications else state.unreadBulletins.size
                                if (n > 0) "${t.title} $n" else t.title
                            },
                        )
                    }
                    val more = { scope.launch { state.loadMore(source, tab) }; Unit }
                    when (tab) {
                        MessagesTab.Notifications -> notificationItems(state, more, ::openNotification)
                        MessagesTab.Bulletins -> bulletinItems(state, more, onOpenBulletin)
                    }
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.notificationItems(
    state: LmsMessagesState,
    onMore: () -> Unit,
    onOpen: (LmsNotification) -> Unit,
) {
    val list = state.notifications.orEmpty()
    if (list.isEmpty() && state.notificationsEnd) item(key = "empty_n") { EmptyLine("暂时没有学堂消息") }
    items(list, key = { "n_${it.id}" }) { n ->
        // 只有刚点开的那条挂键（见 LmsMessagesState.openedNotification）
        val sharedKey = if (n.id == state.openedNotification) state.sharedKeyOf(n) else null
        Box(Modifier.animateItem()) { NotificationRow(n, sharedKey) { onOpen(n) } }
    }
    if (!state.notificationsEnd && state.canPage) item(key = "more_n") {
        MoreFooter(state.notificationOffset, state.loadingMore, state.moreError, onMore)
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.bulletinItems(
    state: LmsMessagesState,
    onMore: () -> Unit,
    onOpen: (LmsBulletin) -> Unit,
) {
    val list = state.bulletins.orEmpty()
    if (list.isEmpty() && state.bulletinError == null) item(key = "empty_b") { EmptyLine("暂时没有公告") }
    // 公告栏里一条公告只有一行（按 unreadKey 去重过），每行都挂键
    items(list, key = { "b_${it.unreadKey()}" }) { b -> Box(Modifier.animateItem()) { BulletinRow(b, state.isUnread(b)) { onOpen(b) } } }
    // 某一路公告拉不下来：已有的照常显示，这里给重试
    if (state.bulletinError != null || !state.bulletinsEnd) item(key = "more_b") {
        MoreFooter(list.size, state.loadingMore, state.bulletinError ?: state.moreError, onMore)
    }
}

/** 列表底部：滑到这里自动翻下一页；失败了停下来，点一下重试。 */
@Composable
private fun MoreFooter(cursor: Int, loading: Boolean, error: String?, onLoad: () -> Unit) {
    LaunchedEffect(cursor) { if (error == null) onLoad() }
    Text(
        when {
            loading -> "加载中…"
            error != null -> "$error，点此重试"
            else -> "加载更多"
        },
        fontSize = 13.sp,
        color = if (error != null) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = !loading, onClick = onLoad).padding(vertical = 14.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

@Composable
private fun EmptyLine(text: String) {
    Text(
        text,
        fontSize = 14.sp,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

/** 一行：左边分组图标，中间「说了什么 · 哪门课」，右边时间和未读点。 */
@Composable
private fun MessageRow(
    icon: ImageVector,
    tint: Color,
    headline: String,
    title: String,
    meta: String,
    unread: Boolean,
    sharedKey: String?,
    onClick: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth()
            // 点开时这一行长成详情页顶上的信息卡（一镜到底）；挂在裁切之前，飞的是整块卡
            .let { if (sharedKey != null) it.lmsShared(sharedKey, shape) else it }
            .clip(shape).background(AppCardColor)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(18.dp), tint = tint)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(headline, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = tint, modifier = Modifier.weight(1f, fill = false))
                if (unread) {
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.size(7.dp).clip(CircleShape).background(cs.error))
                }
            }
            if (title.isNotBlank()) {
                Text(title, fontSize = 15.sp, fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                    color = cs.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(meta, fontSize = 12.sp, color = cs.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun NotificationRow(n: LmsNotification, sharedKey: String?, onClick: () -> Unit) {
    val (icon, tint) = notificationVisual(n.type)
    val meta = listOfNotNull(
        n.courseName.ifBlank { null },
        n.deadline?.let { "截止 ${formatLmsTime(it)}" },
        n.score?.let { "得分 $it" },
        n.timestamp.takeIf { it > 0 }?.let { formatLmsTime(kotlin.time.Instant.fromEpochMilliseconds(it).toString()) },
    ).joinToString(" · ")
    MessageRow(icon, tint, notificationHeadline(n.type), n.title, meta, n.unread, sharedKey, onClick)
}

@Composable
private fun BulletinRow(b: LmsBulletin, unread: Boolean, onClick: () -> Unit) {
    val org = b.courseId == 0
    val meta = listOfNotNull(
        b.classificationName,
        b.createdBy.name.ifBlank { null },
        b.createdAt.takeIf { it.isNotBlank() }?.let(::formatLmsTime),
    ).joinToString(" · ")
    MessageRow(
        icon = if (org) Icons.Default.Campaign else Icons.Default.Announcement,
        tint = if (org) Color(0xFFE65100) else MiuixTheme.colorScheme.primary,
        headline = if (org) "全校公告" else "课程公告",
        title = b.title,
        meta = meta,
        unread = unread,
        sharedKey = bulletinCardKey(b),
        onClick = onClick,
    )
}

/** 消息类型的一句话说法；新站新增的类型按所在分组兜底。 */
private fun notificationHeadline(type: String): String = when (type) {
    "bulletin_created" -> "发布了公告"
    "bulletin_updated" -> "更新了公告"
    "homework_expiring" -> "作业即将截止"
    "homework_opened_for_submission" -> "作业开始提交"
    "homework_review_started", "course_homework_review_remind" -> "作业互评开始"
    "homework_redo" -> "作业被退回重做"
    "course_homework_make_up" -> "作业可以补交"
    "course_homework_remind" -> "作业提醒"
    "homework_score_updated" -> "作业成绩已更新"
    "homework_submitted" -> "作业已提交"
    "inter_score_ended", "intra_score_ended" -> "互评已结束"
    "exam_submit_started" -> "测试开始作答"
    "exam_expiring" -> "测试即将截止"
    "exam_make_up" -> "测试补考"
    "exam_score_updated", "exam_submission_info" -> "测试成绩已更新"
    "discussion_create" -> "发起了讨论"
    "topic_replies", "topic_secondary_replies" -> "讨论有新回复"
    "topic_like" -> "有人赞了你的帖子"
    "discussion_score_updated" -> "讨论成绩已更新"
    "video_clipped", "video_generated" -> "录播已生成"
    "book_live_will_begin" -> "预约的直播即将开始"
    "activity_opened" -> "活动已开放"
    "activity_expiring" -> "活动即将截止"
    "questionnaire_remind" -> "问卷提醒"
    "rollcall_alert" -> "签到提醒"
    "course_deleted" -> "课程已删除"
    else -> LmsNotificationGroups.of(type).let { if (it == LmsNotificationGroups.OTHER) "学堂消息" else it.title }
}

/** 图标与颜色按新站分组（[LmsNotificationGroups]）给，不按类型名猜。 */
@Composable
private fun notificationVisual(type: String): Pair<ImageVector, Color> = when (LmsNotificationGroups.of(type)) {
    LmsNotificationGroups.BULLETIN -> Icons.Default.Campaign to MiuixTheme.colorScheme.primary
    LmsNotificationGroups.HOMEWORK -> Icons.AutoMirrored.Filled.Assignment to Color(0xFF1E88E5)
    LmsNotificationGroups.EXAM -> Icons.Default.Quiz to Color(0xFF8E24AA)
    LmsNotificationGroups.FORUM -> Icons.Default.Forum to Color(0xFF00897B)
    LmsNotificationGroups.LIVE -> Icons.Default.LiveTv to Color(0xFFC62828)
    LmsNotificationGroups.ALERT -> Icons.Default.NotificationImportant to Color(0xFFF4511E)
    else -> Icons.Default.Notifications to MiuixTheme.colorScheme.onSurfaceVariantSummary
}
