package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.lms.KtorLmsBusyException
import com.xjtu.toolbox.lms.KtorLmsExpired
import com.xjtu.toolbox.lms.KtorLmsIdentity
import kotlinx.coroutines.CancellationException
import kotlin.test.*

class PhoneSessionTest {
    @kotlin.test.Test fun queuedLaunchCannotBeRelabelledDuringDecode() {
        var epoch = 7L
        val launches = LaunchSession { epoch }
        launches.restored(epoch)
        val first = launches.generation()
        kotlin.test.assertNull(launches.decode(first) { epoch++; "stale" })
        kotlin.test.assertNull(launches.decode(first) { error("must not parse stale content") })
        kotlin.test.assertEquals("ok", launches.decode(launches.generation()) { "ok" })
    }

    @kotlin.test.Test fun launchGenerationSurvivesInitialRestoreButNotSwitchOrRepeatedRestore() {
        var epoch = 3L
        val launches = LaunchSession { epoch }
        val cold = launches.generation()
        epoch = 5
        launches.restored(3)
        launches.restored(epoch)
        kotlin.test.assertEquals(cold, launches.generation())
        epoch++
        val switched = launches.generation()
        kotlin.test.assertNotEquals(cold, switched)
        launches.restored(epoch)
        kotlin.test.assertEquals(switched, launches.generation())
        epoch++
        kotlin.test.assertNotEquals(switched, launches.generation())
        kotlin.test.assertNotEquals(cold, launches.generation())
    }

    @Test fun accountStoresNeverReuseAnEarlierProcessSnapshot() {
        val suffix = AccountContext.suffixFor("session-0")
        for (store in listOf("schedule_diff", "schedule_unscheduled", "course_colors_seen",
                "self_todos", "notification_sources", "inbox", "lms_submit_log", "library_log", "agent_memory")) {
            assertTrue(isPhoneSessionStore(store + suffix), store)
            assertFalse(isPhoneSessionStore(store + AccountContext.suffixFor(null)), store)
        }
        // Favorites are durable, account-keyed preferences like other app preferences.
        assertFalse(isPhoneSessionStore("library_favorites"))
        assertFalse(isPhoneSessionStore("app_settings"))
        assertTrue(obsoletePhoneCache("schedule_diff_session_0"))
        assertTrue(obsoletePhoneCache("lms_submit_log_session_587"))
        for (name in listOf("self_todos_session_2", "schedule_diffdefault", "library_favorites",
                "schedule_diff_session_3_other", "my_file_session_0")) assertFalse(obsoletePhoneCache(name))
    }

    @Test fun webChangesRequireTheSameLmsIdentityAndRejectOldResponses() = kotlinx.coroutines.test.runTest {
        val identity = KtorLmsIdentity()
        val version = identity.verify { 17 }
        assertEquals(version, identity.verify { error("already verified") })
        assertEquals(17, identity.checkProfile(version, 17))
        assertFailsWith<KtorLmsExpired> { identity.checkProfile(version, 42) }
        assertFailsWith<KtorLmsExpired> { identity.checkProfile(version, null) }
        identity.beginWeb()
        assertFailsWith<KtorLmsBusyException> { identity.checkVersion(version) }
        assertFailsWith<KtorLmsBusyException> { identity.checkProfile(version, 17) }
        val busy = assertFailsWith<KtorLmsBusyException> { identity.verify { 17 } }
        assertEquals(busy.message, phoneErrorMessage(busy, "fallback"))
        identity.endWeb()
        assertFailsWith<KtorLmsExpired> { identity.verify { 42 } }
        assertFailsWith<KtorLmsExpired> { identity.verify { null } }
        assertNotEquals(version, identity.verify { 17 })
    }

    @Test fun sessionErrorsAreLocalizedAndUntrustedMessagesStayHidden() {
        val otherExpired = object : Exception("private details"), SessionExpiredFailure {}
        for (error in listOf(Expired(), KtorLmsExpired(), otherExpired)) {
            assertEquals(FriendlyError.of(Expired()), phoneErrorMessage(error, "fallback"))
        }
        assertEquals("retry", phoneErrorMessage(HostError("retry"), "fallback"))
        assertEquals("fallback", phoneErrorMessage(KtorLmsBusyException(""), "fallback"))
        assertEquals("fallback", phoneErrorMessage(Exception("private details"), "fallback"))
        val cancelled = CancellationException("closed")
        assertSame(cancelled, assertFailsWith<CancellationException> { phoneErrorMessage(cancelled, "fallback") })
    }
}
