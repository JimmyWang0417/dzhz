package com.xjtu.toolbox.home

import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.lms.cachedLmsHome
import kotlinx.coroutines.CancellationException
import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** 随账号源存活。刷新戳和公开卡片共用账号分区，登录源摘要仍由各自的会话缓存管理。 */
internal class HomeRefreshState(
    private val account: String? = null,
    private val publishIfCurrent: (() -> Unit) -> Unit = { it() },
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val learningCache: ScheduleCacheStore? = null,
    private val cachedAttendance: (suspend (String, Long) -> CachedHomeStat?)? = null,
    private val cachedLibrary: ((Long, Long) -> CachedHomeStat?)? = null,
    private val cachedTermReport: (suspend (Long) -> CachedHomeStat?)? = null,
    private val cached: (String) -> Boolean = { false },
) {
    companion object {
        // 不按 loginType 判定：本地学期手账和独立 GitHub 会话也不走校园登录。
        private val publicKeys = setOf(
            HomeFeedSpec.NOTICES, HomeFeedSpec.EMPTY_ROOM, HomeFeedSpec.BUS,
            HomeFeedSpec.YELLOW_PAGE, HomeFeedSpec.CALENDAR,
        ).mapTo(mutableSetOf()) { it.route.id }

        private val lmsKey = HomeFeedSpec.LMS.route.id
        private val scoreKey = HomeFeedSpec.SCORES.route.id
        private val attendanceKey = HomeFeedSpec.ATTENDANCE.route.id
        private val academicKeys = setOf(scoreKey, attendanceKey)
        private val libraryKey = HomeFeedSpec.LIBRARY.route.id
        private val judgeKey = HomeFeedSpec.JUDGE.route.id
        private val couponKey = HomeFeedSpec.COUPON.route.id
        private val changeablePreviews = setOf(libraryKey, judgeKey, couponKey)
        internal val previewKeys = academicKeys + lmsKey + changeablePreviews
        private val termReportKey = HomeFeedSpec.TERM_REPORT.route.id
        private val restoredKeys = publicKeys + previewKeys + termReportKey

        private fun preferences(account: String) =
            keyValueStore("home_refresh" + AccountContext.scheduleSuffix(account), retainCorruptCopy = false)

        // 清缓存时使已显示的副本和正在下载的旧结果同时失效，不影响其他账号。
        private val evictions = mutableStateMapOf<String, Any>()

        fun visitCache(account: String, clear: Boolean): Long {
            if (account.isEmpty()) return 0L
            val store = preferences(account)
            val cache = KeyValueScheduleCacheStore(store)
            val bytes = store.withFreshSnapshot {
                publicKeys.sumOf { id ->
                    val key = MobileHomeSummaries.summaryKey(id)
                    val size = store.getString(key)?.encodeToByteArray()?.size?.toLong() ?: 0L
                    if (clear) {
                        cache.dropJson(key)
                        store.remove(MobileHomeSummaries.stampKey(id))
                    }
                    size
                }
            }
            if (clear) evictions[account] = Any()
            return bytes
        }

        fun clearAccount(account: String) {
            preferences(account).erasePartition()
            evictions.remove(account)
        }
    }

    private val store by lazy { account?.let(::preferences) }
    private val publicCache by lazy { store?.let { KeyValueScheduleCacheStore(it, nowMs = clock) } }
    private val stamps = mutableMapOf<String, Long>()
    val lock = Mutex()
    private val eviction get() = account?.let { evictions[it] }
    private var generation = eviction
    private data class Row(val stat: HomeStat, val validThrough: Long, val inboxVersion: Int? = null)
    private val rows = mutableStateOf<Map<String, Row>>(emptyMap())
    val stats: Map<String, HomeStat> get() {
        val now = clock()
        val visible = if (generation === eviction) rows.value else rows.value - restoredKeys
        return visible.filterValues {
            now <= it.validThrough && (it.inboxVersion == null || it.inboxVersion == InboxStore.version)
        }.mapValues { it.value.stat }
    }

    // 首页持续可见时也要移除过期车次和教室。刷新失败的退避戳不能延长展示期限。
    // 只唤醒本地显示，不触发刷新。更新到达后按新期限重新计时。
    suspend fun observeExpiry() {
        snapshotFlow { rows.value.values.minOfOrNull { it.validThrough } }.collectLatest { deadline ->
            if (deadline == null) return@collectLatest
            while (true) {
                val now = clock()
                if (now > deadline) {
                    rows.value = rows.value.filterValues { now <= it.validThrough }
                    break
                }
                delay(deadline - now + 1)
            }
        }
    }

    // 空收纳也记下读过的版本。只监听当前账号可展示且缺少完整统计的源。
    private val inboxVersions = mutableStateMapOf<String, Int>()

    suspend fun observeAcademicNotices() = coroutineScope {
        val owner = account ?: return@coroutineScope
        for (id in academicKeys) launch { observeAcademicNotice(owner, id) }
    }

    private suspend fun observeAcademicNotice(owner: String, id: String) {
        snapshotFlow {
            inboxVersions[id]?.let { it to InboxStore.version }
        }.collectLatest { update ->
            val (previous, version) = update ?: return@collectLatest
            if (previous == version || generation !== eviction) return@collectLatest
            val notice = withContext(Dispatchers.Default) {
                try {
                    if (cached(id)) null else cachedAcademicNotice(id, InboxStore.load(owner), clock())
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
            }
            publishIfCurrent {
                if (generation === eviction && inboxVersions[id] == previous && version == InboxStore.version) {
                    inboxVersions[id] = version
                    rows.value = if (notice == null) rows.value - id
                    else rows.value + (id to Row(notice.stat, notice.validThrough, version))
                }
            }
        }
    }

    private val retiredPreviews = mutableSetOf<String>()

    /** 本地预览不推进刷新戳。实时查询接管（包括空结果）后，不再复活旧记录。 */
    private suspend fun restorePreviews(feeds: List<HomeFeed>, fromId: String?) {
        val cache = learningCache ?: return
        if (account.isNullOrBlank() || account == com.xjtu.toolbox.account.DEMO_ACCOUNT_ID) return
        for (feed in feeds) {
            val id = feed.route.id
            // 手账由本地日期和归档决定，回到首页时也要检查刚生成的手账，不影响正常校历刷新。
            val report = id == termReportKey && cachedTermReport != null
            if (!report && (id !in previewKeys || id in retiredPreviews)) continue
            // 首次空读可能只是学期、课纲尚未写入。已有的有效预览只在对应详情返回时重读；
            // 图书馆可能被后台提醒撤座，评教和加餐券待办也可能被忽略，随每次刷新检查。
            val previous = rows.value[id]
            if (!report && id !in changeablePreviews && fromId != id &&
                previous != null && previous.inboxVersion == null && clock() <= previous.validThrough) continue
            var inboxVersion: Int? = null
            val saved = try {
                withContext(Dispatchers.Default) {
                    if (report) return@withContext cachedTermReport?.invoke(clock())
                    if (cached(id)) return@withContext null
                    when (id) {
                        lmsKey -> cachedLmsHome(cache, clock)
                        scoreKey -> cachedScoreHome(cache, clock)
                        judgeKey -> cachedJudgeHome(InboxStore.load(account), clock())
                        couponKey -> CouponHome.cached(InboxStore.load(account), clock())
                        libraryKey -> cachedLibrary?.invoke(clock(), feed.ttlNow?.invoke() ?: feed.ttlMs)
                        attendanceKey -> ScheduleCache.readCurrentTerm(cache)?.let { cachedAttendance?.invoke(it, clock()) }
                        else -> null
                    } ?: if (id in academicKeys) {
                        inboxVersion = InboxStore.version
                        cachedAcademicNotice(id, InboxStore.load(account), clock())
                    } else null
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            // 本地记录已被撤销或手账已归档时，撤下先前的提示。
            if (saved != null || previous != null || id in academicKeys) publishIfCurrent {
                if (generation === eviction) {
                    if (id in academicKeys) {
                        val version = inboxVersion
                        if (version == null) inboxVersions.remove(id) else inboxVersions[id] = version
                    }
                    rows.value = if (saved == null) rows.value - id
                    else rows.value + (id to Row(saved.stat, saved.validThrough, inboxVersion))
                }
            }
        }
    }

    /** 先恢复全部可用卡片再判断联网。按共享时限重新读取，避免旧车次覆盖过期结果。 */
    suspend fun restorePublic(feeds: List<HomeFeed>, fromId: String? = null) {
        if (account == null) return
        val ids = feeds.map { it.route.id }.filter { it in publicKeys }
        val current = eviction
        if (generation !== current) {
            rows.value = rows.value - restoredKeys
            inboxVersions.clear()
            retiredPreviews += previewKeys
            stamps.keys.removeAll(publicKeys)
            generation = current
        }
        if (ids.isEmpty()) return restorePreviews(feeds, fromId)
        val restored = withContext(Dispatchers.Default) {
            val result = mutableMapOf<String, Row>()
            publishIfCurrent {
                val cache = publicCache ?: return@publishIfCurrent
                for (id in ids) {
                    runCatching {
                        val stat = MobileHomeSummaries.read(cache, id) ?: return@runCatching
                        val age = cache.ageMsOfJson(MobileHomeSummaries.summaryKey(id)) ?: return@runCatching
                        result[id] = Row(stat, clock() - age + MobileHomeSummaries.displayTtl(id))
                    }
                }
            }
            result
        }
        rows.value = rows.value - ids + restored
        restorePreviews(feeds, fromId)
    }

    suspend fun last(id: String): Long? {
        stamps[id]?.let { return it }
        if (account == null) return null
        // 首次读取时，缺少可展示摘要的卡片不受上一会话退避影响。
        // 部分课程的本地预览不等价于已经完成的首页查询。
        val restored = id in publicKeys && id in stats
        return withContext(Dispatchers.Default) {
            runCatching {
                store?.getString(MobileHomeSummaries.stampKey(id))?.toLongOrNull()?.takeIf { restored || cached(id) }
            }.getOrNull()
        }?.also { stamps[id] = it }
    }

    suspend fun complete(feed: HomeFeed, stat: HomeStat?, now: Long) {
        val id = feed.route.id
        // 券页成功查到空列表会返回“暂无”。null 没有新结论，保留仍有效的历史提示。
        if (id == couponKey && stat == null) {
            mark(id, HomeRefreshPolicy.retryStamp(now, feed.ttlMs, failed = true))
            return
        }
        // 登录源只读功能页的那份摘要，不能用首页的内存副本遮住页面回写。
        inboxVersions.remove(id)
        if (id in previewKeys) retiredPreviews += id
        if (stat == null || feed.loginType != null) rows.value = rows.value - id
        else {
            val until = if (id == termReportKey && cachedTermReport != null) {
                CachedHomeStat.throughCampusDay(stat, now).validThrough
            } else clock() + MobileHomeSummaries.displayTtl(id)
            rows.value = rows.value + (id to Row(stat, until))
        }
        val stamp = when {
            stat == null -> HomeRefreshPolicy.retryStamp(now, feed.ttlMs, failed = false)
            stat.needsRetry -> HomeRefreshPolicy.retryStamp(now, feed.ttlMs, failed = true)
            else -> now
        }
        mark(id, stamp) {
            if (id in publicKeys) publicCache?.let { MobileHomeSummaries.publish(it, feed.route, stat) }
        }
    }

    suspend fun failed(feed: HomeFeed, online: Boolean, now: Long) {
        val id = feed.route.id
        if (id == lmsKey) {
            // 断网不记失败退避。重连后必须能绕过上一次成功的刷新戳。
            if (!online) stamps.remove(id)
            withContext(Dispatchers.Default) {
                publishIfCurrent {
                    if (!online) runCatching { store?.remove(MobileHomeSummaries.stampKey(id)) }
                    learningCache?.let { cache -> runCatching { MobileHomeSummaries.markLmsUnavailable(cache) } }
                }
            }
        }
        if (online) mark(id, HomeRefreshPolicy.retryStamp(now, feed.ttlMs, failed = true))
    }

    suspend fun mark(id: String, value: Long, save: () -> Unit = {}) {
        stamps[id] = value
        if (account != null) withContext(Dispatchers.Default) {
            publishIfCurrent {
                if (id in publicKeys && generation !== eviction) return@publishIfCurrent
                runCatching {
                    save()
                    store?.putString(MobileHomeSummaries.stampKey(id), value.toString())
                }
            }
        }
    }
}
