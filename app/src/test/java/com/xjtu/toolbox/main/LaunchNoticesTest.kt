package com.xjtu.toolbox.main

import android.app.Application
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.platform.initAndroidPlatform
import com.xjtu.toolbox.platform.initDataPlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LaunchNoticesTest {

    private fun createNotices(): LaunchNotices {
        val context = RuntimeEnvironment.getApplication()
        initAndroidPlatform(context)
        initDataPlatform(context)
        return LaunchNotices(context, CredentialStore(context), CoroutineScope(SupervisorJob()))
    }

    @Test
    fun checkOnceExecutesActionOnlyOnce() = runTest {
        val notices = createNotices()

        var count = 0
        notices.checkOnce { count++ }
        notices.checkOnce { count++ }
        assertEquals(1, count)
    }

    @Test
    fun checkOnceResetsLatchWhenCancelledAndRethrows() = runTest {
        val notices = createNotices()

        var cancelled = false
        try {
            notices.checkOnce { throw CancellationException("cancelled") }
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)

        var count = 0
        notices.checkOnce { count++ }
        notices.checkOnce { count++ }
        assertEquals(1, count)
    }

    @Test
    fun reconcileInboxForAccountRunsWithoutDialog() = runTest {
        val notices = createNotices()

        notices.bulletins.reconcileInboxForAccount()
        assertFalse(notices.bulletins.showing)
    }
}
