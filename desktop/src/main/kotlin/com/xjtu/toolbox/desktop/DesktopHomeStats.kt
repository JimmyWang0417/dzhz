package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.bus.BusApi
import com.xjtu.toolbox.calendar.SchoolCalendarApi
import com.xjtu.toolbox.emptyroom.publicRoomSource
import com.xjtu.toolbox.home.HomeCardMoney
import com.xjtu.toolbox.home.HomeLocalData
import com.xjtu.toolbox.home.HomeSites
import com.xjtu.toolbox.home.HomeStatSource
import com.xjtu.toolbox.home.HomeStatStore
import com.xjtu.toolbox.home.HomeStatsHost
import com.xjtu.toolbox.home.publicHomeSources
import com.xjtu.toolbox.library.LibraryBookingTimer
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleHost
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.termreport.TermReportEnv
import com.xjtu.toolbox.yellowpage.mobileYellowPageApi
import java.net.NetworkInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/** 桌面首页要显示的、存在本机的内容。余额、座位这些只在功能页里现取，首页没有。 */
internal class DesktopHomeLocal(
    override val accountId: String?,
    private val host: ScheduleHost,
    override val cache: ScheduleCacheStore,
) : HomeLocalData {
    override fun card(): HomeCardMoney? = null

    override fun seat(): LibrarySeatFact? = null

    override fun seatTimer(): LibraryBookingTimer? = null

    override suspend fun agenda(): TermAgenda? = TermAgenda.load(cache, host.customCourses, accountId, holidays(), host.rememberCourseNames)

    override fun holidays(): Map<LocalDate, String> = host.holidays.peekCached(cache)
}

/** 桌面首页的后台刷新：只有不用登录的几种，不碰学校的登录。 */
internal class DesktopHomeStatsHost(
    override val accountId: String?,
    override val local: HomeLocalData,
    reports: TermReportEnv,
    private val changed: () -> Unit,
) : HomeStatsHost {
    private val epoch = AccountContext.switchEpoch

    override val store = HomeStatStore(local.cache)
    override val sites: HomeSites? = null
    override val sources: List<HomeStatSource> = publicHomeSources(
        bus = BusApi(yellowPageClient),
        // 桌面的黄页页不读缓存，首页这份自己存
        yellowPages = mobileYellowPageApi(yellowPageClient, local.cache),
        calendar = SchoolCalendarApi(),
        rooms = publicRoomSource(),
        reports = reports,
    )

    override fun isCurrent(): Boolean = AccountContext.activeAccountId == accountId && AccountContext.switchEpoch == epoch

    override fun isOnline(): Boolean =
        runCatching { NetworkInterface.networkInterfaces().anyMatch { it.isUp && !it.isLoopback } }.getOrDefault(true)

    override suspend fun onChanged() = withContext(Dispatchers.Main) { changed() }
}
