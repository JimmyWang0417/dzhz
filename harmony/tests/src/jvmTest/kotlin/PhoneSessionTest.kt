package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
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
        val identity = LmsIdentity()
        val version = identity.verify { 17 }
        assertEquals(version, identity.verify { error("already verified") })
        assertEquals(17, identity.checkProfile(version, 17))
        assertFailsWith<Expired> { identity.checkProfile(version, 42) }
        assertFailsWith<Expired> { identity.checkProfile(version, null) }
        identity.beginWeb()
        assertFailsWith<HostError> { identity.checkVersion(version) }
        assertFailsWith<HostError> { identity.checkProfile(version, 17) }
        assertFailsWith<HostError> { identity.verify { 17 } }
        identity.endWeb()
        assertFailsWith<Expired> { identity.verify { 42 } }
        assertFailsWith<Expired> { identity.verify { null } }
        assertNotEquals(version, identity.verify { 17 })
    }
}
