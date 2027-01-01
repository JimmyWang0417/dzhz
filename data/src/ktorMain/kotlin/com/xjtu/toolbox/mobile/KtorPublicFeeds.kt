package com.xjtu.toolbox.mobile

import com.xjtu.toolbox.auth.ktorCampusPublicClient
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.bulletin.BulletinApi
import com.xjtu.toolbox.bulletin.BulletinRules
import com.xjtu.toolbox.bulletin.BulletinStore
import com.xjtu.toolbox.bulletin.PollResult
import com.xjtu.toolbox.bus.BusApi
import com.xjtu.toolbox.calendar.SchoolCalendarSourceCore
import com.xjtu.toolbox.emptyroom.publicRoomSource
import com.xjtu.toolbox.faculty.FacultyKtor
import com.xjtu.toolbox.feedback.FeedbackApi
import com.xjtu.toolbox.feedback.FeedbackPolls
import com.xjtu.toolbox.feedback.FeedbackStore
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.PublicHomeCards
import com.xjtu.toolbox.home.PublicHomeFeeds
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.yellowpage.mobileYellowPageApi
import io.github.dzhz.ui.platform.BitmapLruCache
import io.github.dzhz.ui.platform.decodeImage
import io.github.dzhz.ui.platform.decodeImageSize
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val busApi by lazy { BusApi(ktorCampusPublicClient) }

internal fun publicHomeFeeds(
    cache: ScheduleCacheStore,
    publicRequest: suspend (String, String?) -> String,
    notices: suspend (PublicHomeCards) -> HomeStat?,
) = PublicHomeFeeds(
    notices = notices,
    bus = busApi,
    calendar = SchoolCalendarSourceCore(
        legacyBody = { keyValueStore("phone").getString("calendar") },
    ) { publicRequest(it, null) },
    yellowPage = mobileYellowPageApi(ktorCampusPublicClient, cache),
    rooms = publicRoomSource(ktorCampusPublicClient),
)

/**
 * 反馈页投票区的 Ktor 实现，与 Android `AppFeedbackPolls` 保持 1:1：
 * 投票数据来自公告缓存（经 `publicFeedbackClient` / `ktorCampusPublicClient` 匿名通道拉取），
 * 实时计数与投票写入 `FeedbackApi`。
 */
internal fun ktorFeedbackPolls(): FeedbackPolls = KtorFeedbackPolls

private object KtorFeedbackPolls : FeedbackPolls {
    private const val HISTORY = 10
    private const val OTHER_OPTION = "其他" // l10n-ignore
    private val versionCodeRegex = Regex("""\((\d+)\)""")
    private val store by lazy { BulletinStore() }

    private fun appVersion(): Pair<String, Int?> {
        val label = FeedbackApi.config?.versionLabel?.trim().orEmpty()
        if (label.isEmpty()) return "" to null
        val name = label.substringBefore('(').substringBefore('[').trim()
        val code = versionCodeRegex.find(label)?.groupValues?.getOrNull(1)?.toIntOrNull()
        return name to code
    }

    /** 进行中的（按版本、时间窗筛过），加往期最近 [HISTORY] 条。 */
    private fun select(all: List<Bulletin>, versionName: String, versionCode: Int?): List<Bulletin> {
        val now = Clock.System.now()
        val polls = all.filter { it.isPoll && it.active }
        val open = polls.filter {
            !it.isClosedAt(now) && BulletinRules.isActive(it, now, versionName, versionCode)
        }.sortedByDescending { it.id }
        val closed = polls.filter { it.isClosedAt(now) }.sortedByDescending { it.endsAt }.take(HISTORY)
        return open + closed
    }

    override fun cached(): List<Bulletin> {
        val (versionName, versionCode) = appVersion()
        return select(store.peekCached(), versionName, versionCode)
    }

    override suspend fun refresh(): List<Bulletin>? {
        val (versionName, versionCode) = appVersion()
        val fetched = try {
            store.refreshFeed(versionName, versionCode) {
                BulletinApi.fetch(versionName)?.rawJson
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return null
        } ?: return null
        val selected = select(fetched.items, versionName, versionCode)
        val ids = selected.map { it.id }
        val live = if (FeedbackApi.isConfigured && ids.isNotEmpty()) {
            try {
                FeedbackApi.pollResults(ids)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                emptyMap()
            }
        } else {
            emptyMap()
        }
        return overlayLiveResults(selected, live)
    }

    private fun overlayLiveResults(
        polls: List<Bulletin>,
        live: Map<String, FeedbackApi.PollLiveSummary>,
    ): List<Bulletin> {
        if (live.isEmpty()) return polls
        return polls.map { poll ->
            val summary = live[poll.id] ?: return@map poll
            // 实时结果有人投票（或公告里还没有写回静态结果）时用实时统计覆盖
            if (summary.voters == 0 && poll.results.isNotEmpty()) return@map poll
            val known = poll.options.toSet()
            val otherVotes = summary.counts.entries
                .filter { (opt, _) -> opt !in known }
                .sumOf { it.value }
            val merged = poll.options.map { opt -> PollResult(opt, summary.counts[opt] ?: 0) } +
                if (poll.allowOther || otherVotes > 0) listOf(PollResult(OTHER_OPTION, otherVotes)) else emptyList()
            poll.copy(
                results = merged,
                voters = summary.voters,
            )
        }
    }

    override fun myVote(id: String): List<String>? = store.myVote(id)

    override suspend fun vote(poll: Bulletin, selected: List<String>) {
        FeedbackApi.vote(
            pollId = poll.id,
            selected = selected,
            anonId = FeedbackStore.anonId(),
        )
        store.recordVote(poll.id, selected)
    }
}

internal class FacultyImages(private val transport: FacultyKtor) {
    private val photos = BitmapLruCache(12L * 1024 * 1024)
    fun cached(url: String) = photos[url]

    suspend fun load(url: String) = withContext(Dispatchers.Default) {
        val bytes = transport.photo(url) ?: return@withContext null
        val size = decodeImageSize(bytes) ?: return@withContext null
        decodeImage(bytes, size, 720)
    }?.also { photos[url] = it }
}
