package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.library.*
import com.xjtu.toolbox.inbox.OwnInbox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

internal class PhoneLibrary(
    private val accounts: KtorAccounts,
    private val epoch: Long,
    private val account: String?,
    scope: CoroutineScope,
) {
    private val service = LibraryService(
        exchange = { request -> accounts.withAccount(epoch) { it.libraryRequest(request) } },
        onMyPage = { html, url, booking ->
            val cards = LibraryPages.parseCards(html, url)
            accounts.withIdentityLock {
                if (!isCurrent()) return@withIdentityLock
                updateSeatCard(account, booking)
                LibraryLog.recordCards(account, cards)
                LibraryLog.recordStatus(account, booking?.area, booking?.seatId, booking?.statusText)
            }
        },
    )

    val source = MobileLibrarySource(
        service, scope, Dispatchers.IO, LibraryPlanCache(::appCacheDirectory, ::lastModifiedMillis), ::isCurrent,
    )

    fun publishBooking(booking: MyBookingInfo?, desk: Boolean) {
        accounts.withIdentityLock {
            if (!isCurrent()) return@withIdentityLock
            LibraryLog.recordStatus(account, booking?.area, booking?.seatId, booking?.statusText, desk)
            updateSeatCard(account, booking, desk)
            OwnInbox.publishLibrary(booking, account)
        }
    }

    private fun isCurrent() = account != null && accounts.ownsSession(epoch, account)
}
