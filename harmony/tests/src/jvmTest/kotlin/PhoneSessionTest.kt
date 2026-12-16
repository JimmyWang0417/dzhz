package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import kotlin.test.*

class PhoneSessionTest {
    private val original = AccountContext.activeAccountId

    @AfterTest fun restore() {
        endPhoneSession {}
        AccountContext.activeAccountId = original
    }

    @Test fun accountStoresNeverReuseAnEarlierProcessSnapshot() {
        val suffix = AccountContext.suffixFor("session-0")
        for (store in listOf("schedule_diff", "schedule_unscheduled", "course_colors_seen",
                "self_todos", "notification_sources", "inbox", "lms_submit_log", "library_log", "agent_memory")) {
            assertTrue(isPhoneSessionStore(store + suffix), store)
            assertFalse(isPhoneSessionStore(store + AccountContext.suffixFor(null)), store)
        }
        assertTrue(isPhoneSessionStore("library_favorites"))
        assertFalse(isPhoneSessionStore("app_settings"))
        assertTrue(obsoletePhoneCache("schedule_diff_session_0"))
        assertTrue(obsoletePhoneCache("lms_submit_log_session_587"))
        for (name in listOf("self_todos_session_2", "schedule_diffdefault", "library_favorites",
                "schedule_diff_session_3_other", "my_file_session_0")) assertFalse(obsoletePhoneCache(name))
    }

    @Test fun expiryDoesNotEraseLocalTasksOrLogOutOtherServices() {
        val session = PhoneSession<String>()
        assertTrue(session.verified("teaching"))
        assertTrue(session.verified("lms"))
        val owner = AccountContext.activeAccountId
        assertTrue(session.expire("lms"))
        assertFalse(session.expire("lms"))
        assertEquals(listOf("teaching"), session.sites)
        assertEquals(owner, AccountContext.activeAccountId)
        assertTrue(session.current)
        assertTrue(session.needsReset)
        assertFalse(session.verified("lms"))
    }

    @Test fun webChangesRequireTheSameLmsIdentityAndRejectOldResponses() = kotlinx.coroutines.test.runTest {
        val identity = LmsIdentity()
        val version = identity.verify { 17 }
        assertEquals(version, identity.verify { error("already verified") })
        identity.beginWeb()
        assertFailsWith<HostError> { identity.checkVersion(version) }
        assertFailsWith<HostError> { identity.verify { 17 } }
        identity.endWeb()
        assertFailsWith<Expired> { identity.verify { 42 } }
        assertFailsWith<Expired> { identity.verify { null } }
        assertNotEquals(version, identity.verify { 17 })
    }

    @Test fun recreationRejectsLateLoginsAndClearsOnlyTheOldAccount() {
        val old = PhoneSession<String>()
        assertTrue(old.verified("teaching"))
        val owner = assertNotNull(AccountContext.activeAccountId)
        var cleared: String? = null
        val fresh = PhoneSession<String>(endPhoneSession { cleared = it })
        assertEquals(owner, cleared)
        assertNull(AccountContext.activeAccountId)
        assertFalse(old.verified("lms"))
        assertTrue(fresh.sites.isEmpty())
        assertTrue(fresh.verified("lms"))
        assertNotEquals(owner, AccountContext.activeAccountId)
        assertFalse(old.expire("teaching"))
    }
}
