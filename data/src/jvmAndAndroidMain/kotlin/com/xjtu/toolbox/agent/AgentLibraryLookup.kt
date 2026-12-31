package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.library.AppLibrarySession
import com.xjtu.toolbox.library.LibraryApi
import com.xjtu.toolbox.library.LibraryCampus
import com.xjtu.toolbox.library.LibraryHomeCampus
import com.xjtu.toolbox.library.LibraryPages
import com.xjtu.toolbox.library.SeatLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * 查图书馆预约和空座，能看别的校区。
 *
 * 区域和空座都跟着账号在图书馆系统里的校区走：查别的校区得先切过去，查完切回来，和图书馆页「看一眼别的校区」一个规矩，
 * 不能因为小岱查了一下就把用户的账号留在那边。切走前先记下原校区，中途被杀，下次（这里或图书馆页）照记录切回。
 */
internal class AgentLibraryLookup(site: SiteSession, private val env: AgentToolEnv, private val memory: AgentMemory) {
    private val api = LibraryApi(AppLibrarySession(site))
    private val home = LibraryHomeCampus.forActiveAccount()

    suspend fun query(args: JsonObject): ScheduleAgentResult {
        val booking = api.fetchMyBooking()
        val head = booking.fold({ LibraryAgentQuery.bookingText(it) }) {
            it.checkAgentSessionFailure()
            agentFailure("get_library.booking", it as? Exception)
        }
        val summary = if (booking.isSuccess) LibraryAgentQuery.bookingSummary(booking.getOrNull()) else null
        val result = seats(args, summary)
        return result.copy(text = "$head\n\n${result.text}")
    }

    private suspend fun seats(args: JsonObject, booking: String?): ScheduleAgentResult {
        val current = switchBack(api.getCurrentCampus())
        val requested = args.argStr("campus")?.trim()?.takeIf { it.isNotEmpty() }?.let { arg ->
            LibraryAgentQuery.matchCampus(arg)
                ?: return ScheduleAgentResult(ToolReply.notFound("campus", arg, LibraryCampus.entries.map { it.displayName }))
        }
        val preferred = memory.preferredCampus()?.let { p -> LibraryCampus.entries.firstOrNull { p.contains(it.displayName) } }
        val campus = requested ?: preferred ?: current ?: LibraryCampus.DEFAULT
        suspend fun look() = LibraryAgentQuery(
            floorAreas = { api.getFloorAreas(it) },
            areaStats = { api.cachedAreaStats },
            fallbackAreas = LibraryApi.AREA_MAP,
            seats = { api.getSeats(it) },
            plan = ::plan,
        ).inCampus(campus, args.argStr("area"), booking)
        if (current == null || campus == current) return look()

        home.remember(current)
        val switched = try {
            api.switchCampus(campus)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null // 结果不明，学校可能已经切了：切回记录留着，下次照记录切回
        }
        if (switched != true) {
            if (switched == false) home.remember(null)
            return ScheduleAgentResult(ToolReply.failed("get_library.campus", "切到${campus.displayName}查询失败")) // l10n-ignore
        }
        return try {
            look()
        } finally {
            withContext(NonCancellable) { returnTo(current) }
        }
    }

    /** 上次查别的校区时没切回去的，先切回原校区；返回账号此刻所在的校区。 */
    private suspend fun switchBack(current: LibraryCampus?): LibraryCampus? {
        val origin = home.pending() ?: return current
        if (current == origin) home.remember(null) else if (!returnTo(origin)) return current
        return origin
    }

    private suspend fun returnTo(origin: LibraryCampus): Boolean = try {
        api.switchCampus(origin).also { if (it) home.remember(null) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    private suspend fun plan(area: String): Pair<String, SeatLayout>? {
        val layout = api.getSeatLayout(area)
        val name = LibraryPages.planImageNames(area)[null] ?: return null
        return env.planImage(name) { api.getPlanImage(it) }?.let { name to layout }
    }
}
