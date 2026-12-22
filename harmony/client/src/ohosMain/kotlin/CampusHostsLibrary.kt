package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.library.*
import com.xjtu.toolbox.inbox.OwnInbox
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

internal class PhoneLibrary(
    private val accounts: KtorAccounts,
    private val epoch: Long,
    private val account: String?,
    private val scope: CoroutineScope,
) {
    private val service = LibraryService(
        exchange = { request -> accounts.withAccount(epoch) { it.libraryRequest(request) } },
        onMyPage = { html, url, booking ->
            val cards = LibraryPages.parseCards(html, url)
            val plan = accounts.withIdentityLock {
                if (!isCurrent()) return@withIdentityLock null
                val registration = updateSeatCard(account, booking)
                LibraryLog.recordCards(account, cards)
                LibraryLog.recordStatus(account, booking?.area, booking?.seatId, booking?.statusText)
                registration
            }
            if (plan != null) scope.launch { plan.submit(::isCurrent) }
        },
    )

    private val plans = LibraryPlanCache(::appCacheDirectory, ::lastModifiedMillis)

    suspend fun agentAvailability(args: kotlinx.serialization.json.JsonObject) =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            com.xjtu.toolbox.auth.withSessionGuard(::isCurrent) {
                val reader = service.silentReader()
                val query = com.xjtu.toolbox.agent.LibraryAgentQuery(
                    reader::getFloorAreas, { reader.cachedAreaStats }, LibraryService.AREA_MAP, reader::getSeats,
                ) { code ->
                    val layout = reader.getSeatLayout(code)
                    val name = LibraryPages.planImageNames(code).getValue(null)
                    plans.get(name, reader::getPlanImage)?.let { name to layout }
                }
                query.readOnly(args, reader.getCurrentCampus(interactive = false), reader.fetchMyBooking())
            }
        }

    val source = MobileLibrarySource(
        service, scope, Dispatchers.IO, plans, ::isCurrent,
    )

    fun publishBooking(booking: MyBookingInfo?, desk: Boolean) {
        accounts.withIdentityLock {
            if (!isCurrent()) return@withIdentityLock
            LibraryLog.recordStatus(account, booking?.area, booking?.seatId, booking?.statusText, desk)
            OwnInbox.publishLibrary(booking, account)
        }
    }

    fun confirmDeskBooking(booking: MyBookingInfo, confirmedAtMs: Long) {
        accounts.withIdentityLock {
            if (isCurrent()) confirmQuietSeatAtDesk(account, booking, confirmedAtMs)
        }
    }

    suspend fun refreshQuietSeatWhileActive() {
        val owner = account ?: return
        val reader = service.silentReader()
        while (isCurrent() && bulletinQuietEnabled()) {
            val now = Clock.System.now()
            val refresh = runCatching { claimQuietSeatRefresh(owner, now) }.getOrNull()
            if (refresh == null) {
                // Discover new in-library confirmations while the foreground session is alive.
                delay(60_000L)
                continue
            }
            val wait = refresh.at - now.toEpochMilliseconds()
            if (wait > 0L) {
                delay(wait)
                continue
            }
            val result = try {
                withTimeoutOrNull(60_000L) { reader.fetchMyBooking() }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            result?.onSuccess { booking ->
                val plan = accounts.withIdentityLock {
                    if (isCurrent() && bulletinQuietEnabled()) {
                        updateSeatCard(owner, booking, expectedSeat = refresh.seat)
                    } else null
                }
                plan?.submit(::isCurrent)
            }
        }
    }

    private fun isCurrent() = account != null && accounts.ownsSession(epoch, account)
}
