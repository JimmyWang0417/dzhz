package com.xjtu.toolbox.account

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.data.installRecordStorage
import com.xjtu.toolbox.data.recordPreferences
import com.xjtu.toolbox.data.uninstallRecordStorage
import com.xjtu.toolbox.platform.initAndroidPlatform
import com.xjtu.toolbox.platform.initDataPlatform
import com.xjtu.toolbox.schedule.CalendarSyncIds
import com.xjtu.toolbox.schedule.CourseItem
import kotlinx.datetime.LocalDate
import com.xjtu.toolbox.sports.PendingSportsWrite
import com.xjtu.toolbox.sports.SportsWriteStore
import com.xjtu.toolbox.sports.forAccount
import com.xjtu.toolbox.util.WebViewClearBarrier
import com.xjtu.toolbox.util.WebViewStorageGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AccountWebStorageFailureTest {
    private lateinit var context: Context
    private lateinit var accounts: AccountStore
    private lateinit var holder: Holder
    private lateinit var manager: AccountManager
    private lateinit var guard: WebViewStorageGuard

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        context = RuntimeEnvironment.getApplication()
        initAndroidPlatform(context)
        initDataPlatform(context)
        accounts = AccountStore()
        accounts.list().forEach { accounts.remove(it.accountId) }
        val prefs = context.getSharedPreferences("synthetic-cleanup", Context.MODE_PRIVATE)
        val failing = object : SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor = throw IllegalStateException("synthetic persistence failure")
        }
        guard = WebViewStorageGuard(failing, WebViewClearBarrier(timeoutMillis = 10) {})
        val sessions = SessionManager()
        holder = Holder(sessions)
        manager = AccountManager(context, accounts, { guard.clear() }, {}).also {
            it.sessionManager = sessions
            it.holder = holder
        }
        val original = Account("issue804-original", "synthetic-password")
        accounts.upsert(original, setActive = true)
        sessions.reconfigureForAccount(AccountContext.suffixFor(original.accountId))
        holder.loadIdentityFromAccount(original)
    }

    @After fun tearDown() {
        AccountContext.activeAccountId = null
        accounts.list().forEach { accounts.remove(it.accountId) }
        Dispatchers.resetMain()
    }

    @Test fun markerFailureDoesNotLeaveLogoutHalfFinished() = runTest {
        manager.logoutCurrent()
        assertNull(AccountContext.activeAccountId)
        assertNull(accounts.activeAccountId())
        assertEquals("", holder.accountId)
        assertNull(manager.sessionManager.credentials)
        assertNotNull(runCatching { guard.awaitReady() }.exceptionOrNull())
        assertNotNull(runCatching { guard.awaitReady(requireConfirmed = false) }.exceptionOrNull())
    }

    @Test fun failedNewAccountLoginRollsBackDespiteMarkerFailure() = runTest {
        // No sites are registered, so the synthetic login fails without making a school request.
        val result = manager.addAccount("issue804-new", "synthetic-password", AccountType.UNDERGRADUATE)
        assertTrue(result.isFailure)
        assertEquals("issue804-original", AccountContext.activeAccountId)
        assertEquals("issue804-original", accounts.activeAccountId())
        assertEquals("issue804-original", holder.accountId)
        assertEquals("issue804-original", manager.sessionManager.credentials?.first)
        assertNull(accounts.get("issue804-new"))
    }

    @Test fun failedReAddPreservesTeachingCalendarUntilExplicitDeletion() = runTest {
        val id = "issue804-original"
        fun teachingKey() = CalendarSyncIds.timetable(
            listOf(CourseItem("测试课程", "教师", "教室", "1", 1, 1, 2, "COURSE")),
            id, "2026-2027-1", LocalDate(2026, 9, 7), 1,
        ) { true }.keys.single()
        val originalKey = teachingKey()
        assertTrue(manager.removeAccount(id, deleteCache = false))
        assertTrue(manager.addAccount(id, "synthetic-password", AccountType.UNDERGRADUATE).isFailure)
        assertEquals(originalKey.accountNamespace, CalendarSyncIds.knownNamespace(id))
        accounts.upsert(Account(id, "synthetic-password"))
        assertEquals(originalKey, teachingKey())
        assertTrue(manager.removeAccount(id, deleteCache = true))
        assertNull(CalendarSyncIds.knownNamespace(id))
    }

    @Test fun failedReAddKeepsCacheRetainedWhenTheAccountWasRemoved() = runTest {
        val suffix = AccountContext.suffixFor("issue-readd")
        val todos = context.getSharedPreferences("self_todos$suffix", Context.MODE_PRIVATE)
        todos.edit().putString("synthetic", "kept").commit()
        val chats = java.io.File(context.filesDir, "agent_sessions$suffix").apply { mkdirs() }
        java.io.File(chats, "s.json").writeText("{}")

        assertTrue(manager.addAccount("issue-readd", "synthetic-password", AccountType.UNDERGRADUATE).isFailure)

        assertEquals("kept", todos.getString("synthetic", null))
        assertTrue(java.io.File(chats, "s.json").exists())
        assertEquals("issue804-original", AccountContext.activeAccountId)
    }

    @Test fun deletingAndReaddingAnAccountRetainsOnlyItsUnresolvedSportsProtection() = runTest {
        val id = "issue804-original"
        val pending = PendingSportsWrite("course", "synthetic-course", attempt = "synthetic-attempt")
        val other = PendingSportsWrite("favorite", "other-course", attempt = "other-attempt")
        SportsWriteStore.forAccount(context, id).save(pending)
        SportsWriteStore.forAccount(context, "issue804-other").save(other)
        assertTrue(manager.removeAccount(id, deleteCache = true))
        assertNull(accounts.get(id))
        accounts.upsert(Account(id, "synthetic-new-password"))
        assertEquals(pending, SportsWriteStore.forAccount(context, id).read())
        assertEquals(other, SportsWriteStore.forAccount(context, "issue804-other").read())
        assertTrue(holder.switchNotice.orEmpty().contains("保护仍保留"))
    }

    @Test fun failedReAddRetainsMigratedHistoryWithoutAnXmlFile() = runTest {
        installRecordStorage(context)
        try {
            val id = "issue-readd-records"
            val suffix = AccountContext.suffixFor(id)
            val history = recordPreferences(context, "major_history$suffix")
            assertTrue(history.edit().putString("records", "[]").commit())
            assertTrue(manager.addAccount(id, "synthetic-password", AccountType.UNDERGRADUATE).isFailure)
            assertEquals("[]", history.getString("records", null))
        } finally {
            uninstallRecordStorage()
        }
    }

    @Test fun deletingAccountOnlyErasesItsOwnMigratedRows() = runTest {
        installRecordStorage(context)
        try {
            val id = "issue804-original"
            val suffix = AccountContext.suffixFor(id)
            val friendSuffix = AccountContext.scheduleSuffix(id)
            val friends = recordPreferences(context, "friend_timetables")
            assertTrue(friends.edit()
                .putString("list$friendSuffix", "[]").putString("overlay$friendSuffix", "first")
                .putString("list_other", "[]").putString("overlay_other", "second").commit())
            val history = recordPreferences(context, "major_history$suffix")
            assertTrue(history.edit().putString("records", "[]").commit())
            val feedback = recordPreferences(context, "feedback")
            assertTrue(feedback.edit().putString("tickets", "[]").commit())

            assertTrue(manager.removeAccount(id, deleteCache = true))
            assertFalse(history.contains("records"))
            assertFalse(friends.contains("list$suffix"))
            assertFalse(friends.contains("overlay$suffix"))
            assertEquals("[]", friends.getString("list_other", null))
            assertEquals("second", friends.getString("overlay_other", null))
            assertEquals("[]", feedback.getString("tickets", null))
        } finally {
            uninstallRecordStorage()
        }
    }

    private class Holder(private val sessions: SessionManager) : AppLoginStateHolder {
        override var accountId = ""
        override var savedUsername = ""
        override var savedPassword = ""
        override var accountType = AccountType.UNDERGRADUATE
        override var activeUsername = ""
        override var cachedNickname: String? = null
        override var ywtbUserInfo: com.xjtu.toolbox.ywtb.UserInfo? = null
        override var switchNotice: String? = null
        override fun clearInMemorySessionState() { accountId = ""; sessions.clearCredentials() }
        override fun loadIdentityFromAccount(account: Account) {
            accountId = account.accountId
            savedUsername = account.accountId
            activeUsername = account.accountId
            savedPassword = account.password
            AccountContext.activeAccountId = account.accountId
            sessions.setCredentials(account.accountId, account.password)
        }
        override suspend fun ensureCampusDetected() {}
        override fun consumeSwitchNotice(): String? = switchNotice.also { switchNotice = null }
    }
}
