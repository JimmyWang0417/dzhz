package com.xjtu.toolbox.home

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.account.siteChannel
import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.libraryRequest
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.degree.AppDegreeSource
import com.xjtu.toolbox.jwapp.JwappApi
import com.xjtu.toolbox.library.LibraryLog
import com.xjtu.toolbox.library.LibraryPages
import com.xjtu.toolbox.library.LibraryService
import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore

/** 绑定静默站点请求，供首页与后台刷新复用。 */
internal class KtorHomeSources(
    private val accounts: KtorAccounts,
    private val epoch: Long,
    private val account: String,
    private val cache: ScheduleCacheStore,
    private val onSeatCardUpdated: (String, MyBookingInfo?) -> (suspend (() -> Boolean) -> Unit)? = { _, _ -> null },
) {
    private fun isCurrent() = accounts.ownsSession(epoch, account)
    private var pendingPlan: (suspend (() -> Boolean) -> Unit)? = null

    private val attendance = AppAttendanceSource(accounts.siteChannel(epoch, LoginType.ATTENDANCE, interactive = false))
    private val scores = JwappApi(accounts.siteChannel(epoch, LoginType.JWAPP, interactive = false))
    private val degree = AppDegreeSource(
        openJwxt = { accounts.siteChannel(epoch, LoginType.JWXT, interactive = false) },
        openJwapp = { accounts.siteChannel(epoch, LoginType.JWAPP, interactive = false) },
    )
    private val library = LibraryService(
        exchange = { request ->
            accounts.withAccount(epoch) { it.libraryRequest(request.copy(interactive = false)) }
        },
        onMyPage = { html, url, booking ->
            val cards = LibraryPages.parseCards(html, url)
            accounts.withIdentityLock {
                if (!isCurrent()) return@withIdentityLock
                pendingPlan = onSeatCardUpdated(account, booking)
                LibraryLog.recordCards(account, cards)
                LibraryLog.recordStatus(account, booking?.area, booking?.seatId, booking?.statusText)
            }
        },
    )

    suspend fun attendance() = attendance.getKqtjCurrentWeek()

    suspend fun attendanceStat(): HomeStat? {
        val stats = attendance()
        val s = DataStrings.current
        if (stats.isEmpty()) return HomeStat(s.ktorHomeAttNoneWeek, s.ktorHomeAttNoStats)
        val total = stats.sumOf { it.total }
        if (total == 0) return HomeStat(s.ktorHomeAttNoneWeek, s.ktorHomeAttNoRecords)
        val ok = stats.sumOf { it.actualCount }
        val abnormal = stats.sumOf { it.abnormalCount }
        val rate = ok * 100 / total
        return HomeStat(
            "$rate%",
            if (abnormal > 0) s.ktorHomeAttWeekAbnormal(ok, total, abnormal) else s.ktorHomeAttWeekOk(ok, total),
            stats.sortedByDescending { it.abnormalCount }.take(PublicHomeCards.TILE_LINES).map {
                HomeLine(
                    "${it.subjectName} · " + if (it.abnormalCount > 0) {
                        s.ktorHomeAttLateAbsent(it.lateCount, it.absenceCount)
                    } else {
                        s.ktorHomeAttActualNormal(it.actualCount, it.total)
                    },
                )
            },
        )
    }

    suspend fun scores(): HomeStat? {
        val terms = scores.getGrade()
        val current = runCatching { scores.getCurrentTerm() }.getOrNull() ?: ScheduleCache.readCurrentTerm(cache)
        val term = terms.firstOrNull { it.termCode == current } ?: terms.firstOrNull() ?: return null
        return HomeStat(
            value = DataStrings.current.ktorHomeCoursesCount(term.scoreList.size),
            detail = term.termName.ifBlank { term.termCode },
        )
    }

    suspend fun degree(): HomeStat? {
        val home = degree.fetchHome()
        if (home.grades.isEmpty()) return null
        val earned = home.grades.filter { it.passed }.distinctBy { it.code.ifEmpty { "NAME:" + it.name } }.sumOf { it.credit }
        val value = home.required?.let { "${formatCredits(earned)}/${formatCredits(it)}" } ?: formatCredits(earned)
        val detail = home.planName.takeIf { it.isNotBlank() }?.let(DataStrings.current::ktorHomeDegreeEarned)
            ?: DataStrings.current.ktorHomeDegreeEarnedShort
        return HomeStat(value = value, detail = detail)
    }

    private fun formatCredits(value: Double): String {
        val tenths = kotlin.math.round(value * 10.0).toLong()
        return if (tenths % 10L == 0L) (tenths / 10L).toString() else (tenths / 10.0).toString()
    }

    suspend fun library(): MyBookingInfo? {
        val booking = try {
            library.fetchMyBooking().getOrThrow()
        } catch (error: Throwable) {
            accounts.withIdentityLock { pendingPlan = null }
            throw error
        }
        val plan = accounts.withIdentityLock { pendingPlan.also { pendingPlan = null } }
        plan?.invoke(::isCurrent)
        return booking
    }

    fun libraryStat(booking: MyBookingInfo?): HomeStat? = booking?.let {
        val seat = it.seatId.orEmpty()
        val status = it.statusText.orEmpty()
        val area = it.area.orEmpty()
        HomeStat(
            value = seat.ifBlank { status.ifBlank { DataStrings.current.ktorHomeLibraryReserved } },
            detail = listOf(area, status).filter { s -> s.isNotBlank() }.joinToString(" · ").ifBlank { null },
            lines = listOf(HomeLine(area.ifBlank { DataStrings.current.ktorHomeLibraryBooking }, "app:${AppRoute.Library.id}", status.ifBlank { null })),
        )
    }
}
