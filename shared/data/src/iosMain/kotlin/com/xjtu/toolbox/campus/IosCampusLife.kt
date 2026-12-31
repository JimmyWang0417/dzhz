@file:OptIn(ExperimentalForeignApi::class)

package com.xjtu.toolbox.campus

import com.xjtu.toolbox.account.coupons
import com.xjtu.toolbox.account.venues
import com.xjtu.toolbox.auth.libraryRequest
import com.xjtu.toolbox.auth.refreshLibraryLogin
import com.xjtu.toolbox.bus.BusApi
import com.xjtu.toolbox.bus.BusSource
import com.xjtu.toolbox.card.CampusCardSource
import com.xjtu.toolbox.card.CampusCardStore
import com.xjtu.toolbox.coupon.CouponSource
import com.xjtu.toolbox.emptyroom.EmptyRoomSource
import com.xjtu.toolbox.emptyroom.directRoomSource
import com.xjtu.toolbox.emptyroom.publicRoomSource
import com.xjtu.toolbox.emptyroom.sessionRooms
import com.xjtu.toolbox.faculty.FacultyDirectSource
import com.xjtu.toolbox.faculty.FacultyKtor
import com.xjtu.toolbox.faculty.FacultySource
import com.xjtu.toolbox.inbox.InboxSource
import com.xjtu.toolbox.library.LibraryLog
import com.xjtu.toolbox.library.LibraryPages
import com.xjtu.toolbox.library.LibraryPlanCache
import com.xjtu.toolbox.library.LibraryService
import com.xjtu.toolbox.library.LibrarySource
import com.xjtu.toolbox.library.MobileLibrarySource
import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.notification.KtorNoticeSource
import com.xjtu.toolbox.notification.NoticeSource
import com.xjtu.toolbox.pay.PaymentCodeSource
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.ss.KtorSsActivitySite
import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.ss.SsActivitySource
import com.xjtu.toolbox.venue.VenueSource
import com.xjtu.toolbox.yellowpage.YellowPageSource
import com.xjtu.toolbox.yellowpage.mobileYellowPageApi
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.timeIntervalSince1970

// ── 要登录的 ──

/** 余额与流水。[interactive] 为 false 时只用现成的登录或静默登录，绝不弹验证码。 */
fun IosCampusSession.campusCard(store: CampusCardStore, interactive: Boolean = true): CampusCardSource =
    accounts.campusCard(epoch, store, interactive)

fun IosCampusSession.paymentCode(): PaymentCodeSource = accounts.paymentCode(epoch, interactive = true)

fun IosCampusSession.mealCoupons(): CouponSource = accounts.coupons(epoch, interactive = true)

/** 场馆的老接口有的回 UTF-8、有的回 GBK，解码时现认。 */
fun IosCampusSession.sportsVenues(): VenueSource = accounts.venues(epoch, ::decodeCampusText)

/**
 * 图书馆座位。[restoreScope] 要比页面活得久：退出页面后还要把临时切走的校区切回来。
 * 每次读到「我的预约」都顺手记进本机的图书馆记录，学期总结要用。
 */
fun IosCampusSession.librarySeats(restoreScope: CoroutineScope): LibrarySource = MobileLibrarySource(
    service = LibraryService(
        exchange = { request -> call { it.libraryRequest(request) } },
        onMyPage = { html, url, booking -> recordLibraryPage(html, url, booking) },
    ),
    restoreScope = restoreScope,
    io = Dispatchers.IO,
    images = LibraryPlanCache(cacheRoot = { iosCachesDirectory() }, modifiedMillis = ::modifiedAt),
    current = { isCurrent() },
)

/** 用户在图书馆页点「重新认证」：丢掉旧登录，重登一次。 */
suspend fun IosCampusSession.reopenLibrary() = call { it.refreshLibraryLogin() }

/** 首页用：静默查一次预约，不弹登录。成功但没有预约时是 `Result.success(null)`。 */
suspend fun IosCampusSession.libraryBookingSilently(): Result<MyBookingInfo?> = withContext(Dispatchers.IO) {
    LibraryService(
        // 不用 silentReader()：它会丢掉页面回调，图书馆记录就断了
        exchange = { request -> call { it.libraryRequest(request.copy(interactive = false)) } },
        onMyPage = { html, url, booking -> recordLibraryPage(html, url, booking) },
    ).fetchMyBooking()
}

private fun IosCampusSession.recordLibraryPage(html: String, url: String, booking: MyBookingInfo?) {
    val cards = LibraryPages.parseCards(html, url)
    publishIfCurrent {
        LibraryLog.recordCards(accountId, cards)
        LibraryLog.recordStatus(accountId, booking?.area, booking?.seatId, booking?.statusText)
    }
}

private fun modifiedAt(path: String): Long {
    val attributes = NSFileManager.defaultManager.attributesOfItemAtPath(path, null)
    val date = attributes?.get(NSFileModificationDate) as? NSDate ?: return 0L
    return (date.timeIntervalSince1970 * 1000).toLong()
}

/** 智慧社区的活动报名。 */
fun IosCampusSession.activities(): SsActivitySource = SsActivityApi(KtorSsActivitySite(accounts, epoch))

/**
 * 学校消息。[silent] 为 false 时下拉刷新可以弹登录；进页自动拉的那次要传 true。
 * [online]：设备此刻有没有网，断网时的失败不记。
 * [requeryBooking]：收纳里有座位待办时，刷新后现查一次预约，签过到的马上消失。
 */
fun IosCampusSession.schoolInbox(silent: Boolean, online: () -> Boolean, requeryBooking: (suspend () -> Unit)? = null): InboxSource =
    accounts.schoolInbox(epoch, accountId, silent, online, requeryBooking)

/** 空闲教室的三档：公开课表、实时占用、直接查教务。后两档用到时才登录。 */
fun IosCampusSession.emptyRooms(): EmptyRoomSource =
    campus.directRoomSource(
        base = campus.sessionRooms { isCurrent() }.source(iosPublicRooms, interactive = true),
        current = { isCurrent() },
    )

// ── 公开的，没有登录信息 ──

/** 公开的当天教室课表，整个 App 共用一份，进出页面不重复下载。 */
val iosPublicRooms: EmptyRoomSource by lazy { publicRoomSource(IosPublicHttp.client) }

val iosBus: BusSource by lazy { BusApi(IosPublicHttp.client) }

fun iosYellowPages(cache: ScheduleCacheStore): YellowPageSource = mobileYellowPageApi(IosPublicHttp.client, cache)

/**
 * 学校各网站的通知。单独一个客户端：[IosPublicHttp] 会给每个请求加上自己的 UA，
 * 和通知请求自带的浏览器 UA 拼成两段，有的站点不认。
 */
val iosNotices: NoticeSource by lazy {
    KtorNoticeSource(
        HttpClient(IosPublicHttp.client.engine) {
            followRedirects = false
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000
                requestTimeoutMillis = 20_000
            }
        },
    )
}

/** 教师主页的检索与照片。 */
object IosFaculty {
    private val transport by lazy { FacultyKtor(IosPublicHttp.client.engine) }

    val source: FacultySource by lazy { FacultyDirectSource(transport, iosWebVpn::fromVpnUrl) }

    fun photoUrl(path: String): String = FacultyDirectSource.absoluteUrl(path)

    /** 学校明确说没有这张时是 null；断网、超时、服务器出错抛异常。 */
    suspend fun photo(url: String): ByteArray? = withContext(Dispatchers.IO) { transport.photo(url) }
}
