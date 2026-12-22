package com.xjtu.toolbox.qrlogin

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.library.LibraryFocus
import com.xjtu.toolbox.library.LibrarySeatQr
import com.xjtu.toolbox.library.focusTarget
import com.xjtu.toolbox.main.BottomTab
import com.xjtu.toolbox.main.MainTabState
import com.xjtu.toolbox.main.openMobileRoute
import com.xjtu.toolbox.nav.AppNavigator
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.*
import kotlinx.coroutines.*
import top.yukonga.miuix.kmp.nav.core.navBackStackOf

class SeatScanNavigationTest {
    private val qr = LibrarySeatQr("L098", "north2east")

    private fun isolated(test: () -> Unit) {
        val id = AccountContext.activeAccountId
        val epoch = AccountContext.switchEpoch
        try {
            AccountContext.advanceSwitchEpoch()
            AccountContext.activeAccountId = "scan-test"
            test()
        } finally {
            AccountContext.activeAccountId = id
            AccountContext.switchEpoch = epoch
        }
    }

    @Test fun onlySuccessfulNavigationDeliversTheSeatOnce() = isolated {
        for ((online, signedIn) in listOf(false to true, true to false, true to true)) {
            val stack = navBackStackOf(AppRoute.Main)
            val nav = AppNavigator(stack)
            nav.navigate(AppRoute.QrScan)
            val owner = LibraryFocus.Owner()
            val messages = mutableListOf<String>()
            openScannedSeat(qr, { nav.popBackStack() }) { pending ->
                assertEquals<AppRoute>(AppRoute.Main, nav.current)
                assertNull(nav.seatRequests.take(owner))
                nav.openMobileRoute(
                    MainTabState(BottomTab.HOME.name), AppRoute.Library, false, false,
                    { online }, { signedIn }, {}, { messages += it }, {}, scannedSeat = pending,
                )
            }
            if (online && signedIn) {
                assertEquals(qr.focusTarget(), nav.seatRequests.take(owner))
                assertTrue(messages.isEmpty())
                nav.popBackStack()
            } else assertEquals(1, messages.size)
            assertNull(nav.seatRequests.take(owner))
            assertEquals<AppRoute>(AppRoute.Main, nav.current)
        }
    }

    @Test fun oldMapAndDelayedWindowHandoffCannotAffectTheNewSession() = isolated {
        val inbox = LibraryFocus.Inbox()
        val old = LibraryFocus.Owner()
        val delayed = LibraryFocus.Request(qr.focusTarget())
        inbox.publish(delayed)
        AccountContext.advanceSwitchEpoch()
        val current = LibraryFocus.Owner()
        assertNull(inbox.take(current))
        val newer = qr.copy(seat = "L099").focusTarget()
        inbox.publish(LibraryFocus.Request(newer))
        inbox.publish(delayed)
        assertNull(inbox.take(old))
        assertEquals(newer, inbox.take(current))
        openScannedSeat(qr, { AccountContext.activeAccountId = "other" }) { fail("stale navigation") }
    }

    @Test fun dismissedLoginAndOtherWindowsCannotReuseTheScan() = isolated {
        val nav = AppNavigator(navBackStackOf(AppRoute.Main))
        val owner = LibraryFocus.Owner()
        nav.navigate(AppRoute.Library)
        nav.seatRequests.publish(LibraryFocus.Request(qr.focusTarget()))
        assertNull(AppNavigator(navBackStackOf(AppRoute.Main)).seatRequests.take(owner))
        nav.popBackStack()
        nav.navigate(AppRoute.Library)
        assertNull(nav.seatRequests.take(owner))
    }

    @Test fun mapReceivesScansAfterRestoreAndOnSameTabWithoutRecreatingIt() = isolated {
        runBlocking {
            val inbox = LibraryFocus.Inbox()
            val owner = LibraryFocus.Owner()
            val results = mutableListOf<LibraryFocus.Target>()
            val first = qr.focusTarget()
            val second = qr.copy(seat = "B12").focusTarget()
            inbox.publish(LibraryFocus.Request(first))
            val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                inbox.observe(owner, { true }) { results += it }
            }
            try {
                assertEquals(listOf(first), results)
                inbox.publish(LibraryFocus.Request(second))
                yield()
                assertEquals(listOf(first, second), results)
                assertNull(inbox.take(owner))
            } finally {
                watcher.cancelAndJoin()
            }
        }
    }

    @Test fun leavingPinnedLibraryInvalidatesTheUnconsumedSeat() = isolated {
        val nav = AppNavigator(navBackStackOf(AppRoute.Main))
        val tabs = MainTabState(BottomTab.HOME.name)
        val library = checkNotNull(com.xjtu.toolbox.main.BarTab.of(AppRoute.Library.id))
        tabs.bar = tabs.bar + library
        fun scan() {
            nav.openMobileRoute(
                tabs, AppRoute.Library, false, false, { true }, { true }, {}, { error(it) }, {},
                scannedSeat = LibraryFocus.Request(qr.focusTarget()),
            )
            assertEquals(library.id, tabs.selectedId)
        }
        val owner = LibraryFocus.Owner()
        scan()
        assertEquals(qr.focusTarget(), nav.seatRequests.take(owner))
        scan()
        tabs.select(BottomTab.HOME)
        assertNull(nav.seatRequests.take(owner))
        scan()
        tabs.jumpHome()
        assertNull(nav.seatRequests.take(owner))
        scan()
        assertTrue(tabs.back(tabs.bar.map { it.id }.toSet()))
        assertNull(nav.seatRequests.take(owner))
    }

    @Test fun scannerRejectsDuplicateHiddenDisposedAndReplacedSessions() = isolated {
        fun attempt() = ScanAttempt(AccountContext.switchEpoch)
        val active = attempt()
        assertFalse(active.accept(false))
        assertTrue(active.accept(true))
        assertFalse(active.accept(true))
        val closed = attempt()
        closed.close()
        assertFalse(closed.accept(true))
        val old = attempt()
        AccountContext.advanceSwitchEpoch()
        assertFalse(old.accept(true))
        val replaced = attempt()
        AccountContext.activeAccountId = "other"
        assertFalse(replaced.accept(true))
    }
}
