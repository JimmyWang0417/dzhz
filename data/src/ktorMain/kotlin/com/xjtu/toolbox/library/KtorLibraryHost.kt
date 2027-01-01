package com.xjtu.toolbox.library

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.agent.LibraryAgentQuery
import com.xjtu.toolbox.agent.ScheduleAgentResult
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.agent.argStr
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.libraryRequest
import com.xjtu.toolbox.auth.refreshLibraryLogin
import com.xjtu.toolbox.auth.withSessionGuard
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.platform.keyValueStore
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

internal data class QuietSeatRefreshTarget(
    val at: Long,
    val seat: LibrarySeatFact?,
)

internal class KtorLibraryHost(
    private val accounts: KtorAccounts,
    private val epoch: Long,
    private val account: String?,
    private val scope: CoroutineScope,
    private val cacheDirectory: suspend () -> String,
    private val lastModifiedMillis: (String) -> Long,
    private val readTimer: () -> LibraryBookingTimer?,
    private val writeTimer: (LibraryBookingTimer?) -> Unit,
    private val invalidateHome: () -> Unit,
    private val onMyPageSeatCard: (String?, MyBookingInfo?) -> (suspend (() -> Boolean) -> Unit)? = { _, _ -> null },
    private val onDeskBookingConfirmed: (String?, MyBookingInfo, Long) -> Unit = { _, _, _ -> },
    private val bulletinQuietEnabled: () -> Boolean = { false },
    private val claimQuietSeatRefresh: (String, Instant) -> QuietSeatRefreshTarget? = { _, _ -> null },
    private val onQuietSeatRefreshed: (String, MyBookingInfo?, LibrarySeatFact?) -> (suspend (() -> Boolean) -> Unit)? = { _, _, _ -> null },
) {
    // Both pages share this order under the account lock. A local action invalidates all older reads.
    private val history = KtorBookingHistoryOrder()

    private fun beginHistoryRead(): (String, String, MyBookingInfo?) -> Unit {
        val order = accounts.withIdentityLock { history.begin() }
        return { html, url, booking ->
            val cards = LibraryPages.parseCards(html, url)
            val submit = accounts.withIdentityLock {
                if (!isCurrent()) throw StaleSessionOperation()
                if (!history.accept(order)) throw LibraryBookingQuery.Superseded()
                val registration = onMyPageSeatCard(account, booking)
                LibraryLog.recordCards(account, cards)
                LibraryLog.recordStatus(account, booking?.area, booking?.seatId, booking?.statusText)
                registration
            }
            if (submit != null) scope.launch {
                submit { accounts.withIdentityLock { isCurrent() && history.isCurrent(order) } }
            }
        }
    }

    private val service = LibraryService.observingBookings(
        exchange = { request -> accounts.withAccount(epoch) { it.libraryRequest(request) } },
        begin = ::beginHistoryRead,
    )
    private val homeReader = LibraryService.observingBookings(
        exchange = { request -> accounts.withAccount(epoch) { it.libraryRequest(request.copy(interactive = false)) } },
        begin = ::beginHistoryRead,
    )

    fun needsHomeRefresh(): Boolean = accounts.withIdentityLock { history.needsHomeRefresh }

    suspend fun readForHome(publish: (MyBookingInfo?) -> Unit) {
        val action = accounts.withIdentityLock { history.lastAction }
        homeReader.fetchMyBooking().onSuccess { booking ->
            accounts.withIdentityLock {
                if (isCurrent()) history.publishHome(action) { publish(booking) }
            }
        }
    }

    private val plans = LibraryPlanCache(cacheDirectory, lastModifiedMillis)

    private fun homeCampus(): LibraryHomeCampus? = account?.takeIf { it.isNotBlank() }?.let {
        LibraryHomeCampus(keyValueStore(LibraryHomeCampus.PREF_NAME), AccountContext.suffixFor(it))
    }

    private fun libraryQuery(reader: LibraryService) = LibraryAgentQuery(
        reader::getFloorAreas, { reader.cachedAreaStats }, LibraryService.AREA_MAP, reader::getSeats,
    ) { code ->
        val layout = reader.getSeatLayout(code)
        val name = LibraryPages.planImageNames(code).getValue(null)
        plans.get(name, reader::getPlanImage)?.let { name to layout }
    }

    private suspend fun trySwitchCampus(target: LibraryCampus): Boolean? {
        if (!isCurrent()) throw StaleSessionOperation()
        return try {
            service.switchCampus(target, interactive = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is SessionExpiredFailure || e is AccountSwitchedFailure) throw e
            null
        }
    }

    suspend fun agentAvailability(args: JsonObject): ScheduleAgentResult =
        withContext(Dispatchers.IO) {
            withSessionGuard(::isCurrent) {
                val reader = service.silentReader()
                libraryQuery(reader).readOnly(args, reader.getCurrentCampus(interactive = false), reader.fetchMyBooking())
            }
        }

    suspend fun agentAvailabilityWithCampusSwitch(
        args: JsonObject,
        preferredCampus: String? = null,
    ): ScheduleAgentResult = withContext(Dispatchers.IO) {
        withSessionGuard(::isCurrent) {
            val reader = service.silentReader()
            val bookingResult = reader.fetchMyBooking()
            val reservation = bookingResult.fold(LibraryAgentQuery::bookingText) {
                if (it is CancellationException || it is AccountSwitchedFailure || it is SessionExpiredFailure) throw it
                ToolReply.failed("get_library.booking", null)
            }
            val bookingSummary = bookingResult.getOrNull()?.let(LibraryAgentQuery::bookingSummary)
            fun message(reason: String) = ScheduleAgentResult("$reservation\n\n$reason")

            var current = reader.getCurrentCampus(interactive = false)
            if (!isCurrent()) throw StaleSessionOperation()

            val home = homeCampus()
            home?.pending()?.let { back ->
                if (!isCurrent()) throw StaleSessionOperation()
                val restored = current == back || trySwitchCampus(back) == true
                if (restored && isCurrent()) {
                    home.remember(null)
                    current = back
                }
            }

            val arg = args.argStr("campus")?.trim()?.takeIf { it.isNotEmpty() }
            val requested = arg?.let {
                LibraryAgentQuery.matchCampus(it)
                    ?: return@withSessionGuard message(ToolReply.notFound("campus", it, LibraryCampus.entries.map { c -> c.displayName }))
            }
            val preferred = if (requested != null) null else preferredCampus?.trim()?.takeIf { it.isNotEmpty() }
                ?.let(LibraryAgentQuery::matchCampus)
            val original = current ?: return@withSessionGuard message(ToolReply.failed("get_library.campus", DataStrings.current.ktorLibraryCampusUnknown))
            val target = requested ?: preferred ?: original
            val away = target != original

            if (away) {
                if (!isCurrent()) throw StaleSessionOperation()
                home?.remember(original)
            }
            val switchOutcome: Boolean? = if (!away) false else trySwitchCampus(target)
            val switched = switchOutcome == true
            if (away && switchOutcome == false && isCurrent()) {
                home?.remember(null)
            }
            if (away && !switched) {
                return@withSessionGuard message(ToolReply.failed("get_library.campus", DataStrings.current.ktorLibraryCampusSwitchFailed(target.displayName)))
            }

            try {
                if (!isCurrent()) throw StaleSessionOperation()
                val result = libraryQuery(reader).inCampus(target, args.argStr("area"), bookingSummary)
                if (!isCurrent()) throw StaleSessionOperation()
                result.copy(text = "$reservation\n\n${result.text}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is SessionExpiredFailure || e is AccountSwitchedFailure) throw e
                message(ToolReply.failed("get_library.seats", null))
            } finally {
                if (switched) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        if (isCurrent()) {
                            val restored = try {
                                service.switchCampus(original, interactive = false)
                            } catch (_: Exception) {
                                false
                            }
                            if (restored && isCurrent()) {
                                home?.remember(null)
                            }
                        }
                    }
                }
            }
        }
    }

    val source = AppLibrarySource(
        service = service,
        images = plans,
        restoreScope = scope,
        current = ::isCurrent,
    )

    suspend fun reAuthenticate() {
        withContext(Dispatchers.IO) {
            withSessionGuard(::isCurrent) {
                accounts.withAccount(epoch) { it.refreshLibraryLogin() }
            }
        }
    }

    // One host per session. A late refresh must not undo a more recent local action.
    private var acceptedAt = 0L
    private var actedAt = 0L

    fun publishBooking(booking: MyBookingInfo?, desk: Boolean, askedAt: Long) {
        accounts.withIdentityLock {
            val now = Clock.System.now().toEpochMilliseconds()
            if (!isCurrent() || !LibraryBookingOrder.accepts(askedAt, acceptedAt, actedAt, now)) return@withIdentityLock
            acceptedAt = askedAt
            LibraryLog.recordStatus(account, booking?.area, booking?.seatId, booking?.statusText, desk)
            OwnInbox.publishLibrary(booking, account)
            // Store the same epoch timestamp as the accepted query, even if the UI replays it later.
            if (desk && booking != null) onDeskBookingConfirmed(account, booking, askedAt)
            val previous = readTimer()
            val timer = LibraryCountdownRules.reconcile(booking, previous, now)
            if (timer != previous) writeTimer(timer)
        }
    }

    fun acted(timer: LibraryBookingTimer?) {
        accounts.withIdentityLock {
            if (!isCurrent()) return@withIdentityLock
            history.acted()
            invalidateHome()
            actedAt = Clock.System.now().toEpochMilliseconds()
            writeTimer(timer)
        }
    }

    suspend fun refreshQuietSeatWhileActive() {
        val owner = account ?: return
        val reader = service.silentReader()
        while (isCurrent() && bulletinQuietEnabled()) {
            val now = Clock.System.now()
            val refresh = runCatching { claimQuietSeatRefresh(owner, now) }.getOrNull()
            if (refresh == null) {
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
                val submit = accounts.withIdentityLock {
                    if (isCurrent() && bulletinQuietEnabled()) {
                        onQuietSeatRefreshed(owner, booking, refresh.seat)
                    } else null
                }
                submit?.invoke(::isCurrent)
            }
        }
    }

    private fun isCurrent() = account != null && accounts.ownsSession(epoch, account)
}
