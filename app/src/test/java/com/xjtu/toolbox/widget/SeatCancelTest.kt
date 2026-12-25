package com.xjtu.toolbox.widget

import android.content.Intent
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.notification.LibraryActionReceiver
import com.xjtu.toolbox.notification.LibraryReminderWorker
import com.xjtu.toolbox.notification.blockedReason
import com.xjtu.toolbox.platform.initAndroidPlatform
import com.xjtu.toolbox.widget.smart.SeatKey
import com.xjtu.toolbox.widget.smart.SmartKeyKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 智能卡片上的「取消预约」：点图标只弹确认框，确认了才真的发出去。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SeatCancelTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() = initAndroidPlatform(app)

    private fun pending(kind: SmartKeyKind, action: String) =
        shadowOf(SmartWidgetUpdater.keyIntent(app, widgetId = 7, slot = 1, SeatKey(kind, action, action)))

    private fun sentActions() = shadowOf(app).broadcastIntents
        .filter { it.action == LibraryActionReceiver.INTENT_ACTION }
        .map { it.component?.className to it.getStringExtra(LibraryReminderWorker.KEY_ACTION) }

    private fun openAndClick(button: String) {
        val intent = Intent(pending(SmartKeyKind.CANCEL, "取消预约").savedIntent)
        ActivityScenario.launch<SeatCancelActivity>(intent).use {
            compose.onNode(hasText(button) and hasClickAction()).performClick()
            compose.waitForIdle()
        }
    }

    @Test
    fun `取消预约打开确认框，其他座位键照旧直接发`() {
        val cancel = pending(SmartKeyKind.CANCEL, "取消预约")
        assertTrue(cancel.isActivity)
        assertEquals(SeatCancelActivity::class.java.name, cancel.savedIntent.component?.className)
        assertTrue(pending(SmartKeyKind.CHECKIN, "入馆签到").isBroadcast)
    }

    @Test
    fun `点取消什么都不发`() {
        openAndClick("取消")
        assertEquals(emptyList<Any>(), sentActions())
    }

    @Test
    fun `确认后发出取消预约`() {
        openAndClick("取消预约")
        assertEquals(listOf(LibraryActionReceiver::class.java.name to "取消预约"), sentActions())
    }

    /** 确认框弹着时桌面又点了一次（换过座）：框里换成新的座位，转给后台的也是它。 */
    @Test
    fun `再次点开换成最新的座位，确认时带上座位号`() {
        val prefs = app.getSharedPreferences("library_seat_fact${com.xjtu.toolbox.account.AccountContext.safeSuffix()}", 0)
        fun save(seat: String) = prefs.edit().putString("seat", seat).putString("status", "已预约").putLong("at", 1L).commit()
        save("056")
        val intent = Intent(pending(SmartKeyKind.CANCEL, "取消预约").savedIntent)
        ActivityScenario.launch<SeatCancelActivity>(intent).use { scenario ->
            save("101")
            scenario.onActivity { androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, intent) }
            compose.waitForIdle()
            compose.onNode(hasText("取消预约") and hasClickAction()).performClick()
            compose.waitForIdle()
        }
        assertEquals("101", shadowOf(app).broadcastIntents.last().getStringExtra(LibraryActionReceiver.KEY_SEAT))
    }

    @Test
    fun `现查到的不是框里那个座位就不取消`() {
        val now = LibrarySeatFact("101", "", "已预约", listOf("取消预约"), at = 1L)
        assertEquals("预约已变为 101，请打开 App 确认", blockedReason("取消预约", "056", now, available = true))
        assertEquals(null, blockedReason("取消预约", "101", now, available = true))
        // 预约还在、学校却没给取消按钮：不能当成取消成功
        assertEquals("现在不能取消预约，请打开 App 查看", blockedReason("取消预约", "101", now, available = false))
        assertEquals(null, blockedReason("取消预约", "101", null, available = false))
        assertEquals(null, blockedReason("入馆签到", null, now, available = false))
    }

    @Test
    fun `正文写清座位，没签到的提醒三十分钟限制`() {
        val booked = LibrarySeatFact("056", "南楼二层大厅", "已预约", listOf("取消预约"), at = 1L)
        assertEquals("座位 056（南楼二层大厅）\n取消后 30 分钟内不能再预约。", seatCancelSummary(booked))
        assertEquals("座位 056（南楼二层大厅）", seatCancelSummary(booked.copy(status = "使用中")))
        assertEquals("取消后 30 分钟内不能再预约。", seatCancelSummary(null))
    }
}
