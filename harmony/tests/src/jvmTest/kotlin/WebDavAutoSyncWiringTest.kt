package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.agent.PidaiDeferredPayload
import com.xjtu.toolbox.notification.CampusWatch
import com.xjtu.toolbox.notification.LibraryReminderDeadline
import com.xjtu.toolbox.notification.NoticeWatchSchedule
import com.xjtu.toolbox.platform.AssetPartition
import com.xjtu.toolbox.platform.WEBDAV_CREDENTIALS_STORE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebDavAutoSyncWiringTest {

    @Test
    fun workIdDoesNotCollideWithAnyExistingDeferredTask() {
        val reservedIds = buildSet {
            addAll(NoticeWatchSchedule.tasks(NoticeWatchSchedule.Plan.PERIODIC_AND_INITIAL).map { it.id })
            add(3) // CommunityWatch.ID
            addAll(CampusWatch.entries.map { it.taskId })
            addAll(LibraryReminderDeadline.ids)
            add(PidaiDeferredPayload.WORK_ID)
        }
        assertEquals(21, WebDavAutoSyncWork.WORK_ID)
        assertFalse(WebDavAutoSyncWork.WORK_ID in reservedIds, "work ID 21 collided with $reservedIds")
        assertEquals("webdav_auto_sync", WebDavAutoSyncWork.WORK_NAME)
        assertEquals(setOf(1, 2, 3, 4, 5, 6, 7, 10, 11, 12, 13, 20), reservedIds)
    }

    @Test
    fun intervalHonorsTwoHourWorkSchedulerFloorAndZeroDisablesPeriodicRun() {
        val twoHoursMs = 2 * 60 * 60 * 1000L
        assertEquals(twoHoursMs, WebDavAutoSyncWork.MIN_INTERVAL_MS)
        assertEquals(0L, WebDavAutoSyncWork.intervalMs(0))
        assertEquals(0L, WebDavAutoSyncWork.intervalMs(-15))
        assertEquals(twoHoursMs, WebDavAutoSyncWork.intervalMs(30))
        assertEquals(twoHoursMs, WebDavAutoSyncWork.intervalMs(120))
        assertEquals(4 * 60 * 60 * 1000L, WebDavAutoSyncWork.intervalMs(240))

        val scheduled = WebDavAutoSyncWork.deferredTask(
            activeAccountId = "2210000001",
            configured = true,
            enabled = true,
            pausedAuth = false,
            intervalMinutes = 30,
            hasCredentials = true,
        )
        assertTrue(scheduled.enabled)
        assertEquals(21, scheduled.id)
        assertEquals(twoHoursMs, scheduled.intervalFor(twoHoursMs))
    }

    @Test
    fun failClosedGatingRejectsMissingAccountDemoDisabledPauseAndMissingCredentials() {
        assertTrue(
            WebDavAutoSyncWork.shouldRun(
                activeAccountId = "2210000001",
                configured = true,
                enabled = true,
                pausedAuth = false,
                hasCredentials = true,
            ),
        )
        assertFalse(WebDavAutoSyncWork.shouldRun(null, true, true, false, true))
        assertFalse(WebDavAutoSyncWork.shouldRun("", true, true, false, true))
        assertFalse(WebDavAutoSyncWork.shouldRun("   ", true, true, false, true))
        assertFalse(WebDavAutoSyncWork.shouldRun(DEMO_ACCOUNT_ID, true, true, false, true))
        assertFalse(WebDavAutoSyncWork.shouldRun("2210000001", false, true, false, true))
        assertFalse(WebDavAutoSyncWork.shouldRun("2210000001", true, false, false, true))
        assertFalse(WebDavAutoSyncWork.shouldRun("2210000001", true, true, true, true))
        assertFalse(WebDavAutoSyncWork.shouldRun("2210000001", true, true, false, false))

        val openOnly = WebDavAutoSyncWork.deferredTask(
            activeAccountId = "2210000001",
            configured = true,
            enabled = true,
            pausedAuth = false,
            intervalMinutes = 0,
            hasCredentials = true,
        )
        assertFalse(openOnly.enabled)
        assertEquals(0L, openOnly.intervalMs)
        assertEquals(0L, openOnly.intervalFor(WebDavAutoSyncWork.MIN_INTERVAL_MS))

        val guestTask = WebDavAutoSyncWork.deferredTask(
            activeAccountId = null,
            configured = true,
            enabled = true,
            pausedAuth = false,
            intervalMinutes = 120,
            hasCredentials = true,
        )
        assertFalse(guestTask.enabled)
        assertEquals(0L, guestTask.intervalMs)
    }

    @Test
    fun assetPartitionAllowsOnlyWebDavUsernameAndPasswordInCredentialVault() {
        val partition = AssetPartition(WEBDAV_CREDENTIALS_STORE, null)
        assertEquals("webdav_credentials", WebDavAutoSyncWork.CREDENTIALS_STORE)
        assertTrue(partition.allows("username"))
        assertTrue(partition.allows("password"))
        assertFalse(partition.allows("server_url"))
        assertFalse(partition.allows("token"))
        assertFalse(partition.allows(""))
        assertNull(partition.ownerLabel("username"))
        assertNull(partition.ownerLabel("password"))
        assertFailsWith<IllegalArgumentException> { partition.ownerLabel("server_url") }
    }
}
