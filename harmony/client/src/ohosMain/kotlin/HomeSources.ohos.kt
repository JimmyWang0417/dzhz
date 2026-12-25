package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.attendance.AttendanceSite
import com.xjtu.toolbox.attendance.AttendanceRecordStore
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.home.CachedHomeStat
import com.xjtu.toolbox.home.cachedAttendanceHome
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.libraryRequest
import com.xjtu.toolbox.auth.readScores
import com.xjtu.toolbox.degree.AppDegreeSourceCore
import com.xjtu.toolbox.degree.DegreeJwxtRequest
import com.xjtu.toolbox.degree.degreeGrades
import com.xjtu.toolbox.home.degreeHomeStat
import com.xjtu.toolbox.home.LibraryHomeReading
import com.xjtu.toolbox.home.loadLibraryHome
import com.xjtu.toolbox.home.cachedLibraryHome
import com.xjtu.toolbox.library.LibraryLog
import com.xjtu.toolbox.library.LibraryPages
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.platform.withFreshSnapshot
import kotlinx.serialization.json.Json
import com.xjtu.toolbox.home.loadScoreHome
import com.xjtu.toolbox.jwapp.JwappApiCore
import com.xjtu.toolbox.library.LibraryService
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore

/** 绑定已有的静默站点请求，格式和回退规则由共享首页处理。 */
internal class PhoneHomeSources(
    private val accounts: KtorAccounts,
    private val epoch: Long,
    private val account: String,
    private val cache: ScheduleCacheStore,
) {
    private fun isCurrent() = accounts.ownsSession(epoch, account)
    private var pendingPlan: LibraryRegistration? = null

    private val attendance = AppAttendanceSource(AttendanceSite(accounts, epoch, interactive = false))
    private val scores = JwappApiCore { url, json, _ ->
        accounts.withAccount(epoch) { it.readScores(url, json, interactive = false) }
    }
    private val degree = AppDegreeSourceCore(
        request = DegreeJwxtRequest { url, form, headers ->
            accounts.withAccount(epoch) {
                it.requestJwxt(CasRequest(url, headers, form?.toList()), interactive = false)
            }
        },
        grades = { scores.getGrade().degreeGrades() },
    )
    private val library = LibraryService(
        exchange = { request ->
            accounts.withAccount(epoch) { it.libraryRequest(request.copy(interactive = false)) }
        },
        onMyPage = { html, url, booking ->
            val cards = LibraryPages.parseCards(html, url)
            accounts.withIdentityLock {
                if (!isCurrent()) return@withIdentityLock
                pendingPlan = updateSeatCard(account, booking)
                LibraryLog.recordCards(account, cards)
                LibraryLog.recordStatus(account, booking?.area, booking?.seatId, booking?.statusText)
            }
        },
    )

    suspend fun attendance() = attendance.getKqtjCurrentWeek()

    suspend fun cachedAttendance(term: String, now: Long): CachedHomeStat? {
        if (!isCurrent()) return null
        val owner = accounts.state.value.active?.takeIf { it.accountId == account } ?: return null
        val shard = AttendanceRecordStore.loadForWidget(owner.accountType == AccountType.POSTGRADUATE, term, account)
            ?.takeIf { it.termCode == term } ?: return null
        if (!isCurrent()) return null
        return cachedAttendanceHome(
            term, now, shard.fullScanAt, shard.fetchedAt, AttendanceRecordStore.FRESH_TTL_MS,
            shard.records, attendance::computeCourseStatsFromRecords,
        )
    }

    suspend fun scores() = loadScoreHome(
        grades = { scores.getGrade() },
        currentTerm = scores::getCurrentTerm,
        cachedTerm = { ScheduleCache.readCurrentTerm(cache) },
    )

    suspend fun degree() = degreeHomeStat(degree.fetchHome())

    fun cachedLibrary(now: Long, interval: Long): CachedHomeStat? {
        if (!isCurrent()) return null
        val owner = accounts.state.value.active?.takeIf { it.accountId == account } ?: return null
        val prefs = smartPrefs(account)
        val raw = prefs.withFreshSnapshot { prefs.getString("seat") } ?: return null
        if (!isCurrent()) return null
        return cachedLibraryHome(Json.decodeFromString<LibrarySeatFact>(raw), owner.lastUsedAt, now, interval)
    }

    suspend fun library(): LibraryHomeReading {
        val reading = try {
            loadLibraryHome(
                AccountContext.suffixFor(account), library::fetchMyBooking, library::getSeatLayout,
            )
        } catch (error: Throwable) {
            accounts.withIdentityLock { pendingPlan = null }
            throw error
        }
        val plan = accounts.withIdentityLock { pendingPlan.also { pendingPlan = null } }
        plan?.submit(::isCurrent)
        return reading
    }
}
