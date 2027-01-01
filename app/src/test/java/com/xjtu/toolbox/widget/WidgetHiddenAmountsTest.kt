package com.xjtu.toolbox.widget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import com.xjtu.toolbox.R
import com.xjtu.toolbox.archive.AndroidPrefsBackend
import com.xjtu.toolbox.archive.AppArchiveImport
import com.xjtu.toolbox.archive.AppArchiveImportTarget
import com.xjtu.toolbox.archive.AppArchivePlanOutcome
import com.xjtu.toolbox.archive.AppArchiveUx
import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveImportOutcome
import com.xjtu.toolbox.archive.ExportOptions
import com.xjtu.toolbox.archive.StoreArchive
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.archive.remote.WebDavSyncStore
import com.xjtu.toolbox.archive.sync.SyncOutcome
import com.xjtu.toolbox.card.CampusCardCache
import com.xjtu.toolbox.platform.initAndroidPlatform
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.ui.PrivateThings
import com.xjtu.toolbox.ui.connectUiStore
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.util.CampusZoneId
import com.xjtu.toolbox.widget.smart.SmartArbiter
import io.github.dzhz.ui.platform.UiStore
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 桌面小组件跟随「隐藏余额和成绩」（#1575）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class WidgetHiddenAmountsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val today = LocalDate.now(CampusZoneId)
    private val amounts = listOf("42.50", "18.25", "4.25", "9.50", "4.50")

    private val openStore = UiStore.open

    @Before
    fun cacheBalance() {
        initAndroidPlatform(app)
        connectUiStore()
        PrivateThings.hidesAmounts = false
        CampusCardCache.cardPrefs(app).edit()
            .putFloat("card_balance_cache", 42.5f)
            .putString("card_today_date", today.toString())
            .putFloat("card_today_spend_cache", 18.25f)
            .putFloat("card_today_breakfast_cache", 4.25f)
            .putFloat("card_today_lunch_cache", 9.5f)
            .putFloat("card_today_dinner_cache", 4.5f)
            .putLong("card_cache_time", today.atTime(11, 37).atZone(CampusZoneId).toInstant().toEpochMilli())
            .commit()
    }

    @After
    fun restore() {
        PrivateThings.onHidesAmountsChanged = {}
        PrivateThings.hidesAmounts = false
        UiStore.open = openStore
    }

    private val broadcasts = mutableListOf<Intent>()

    /** 和 XjtuApp 启动时接的是同一个函数，只把广播截下来。 */
    private fun follow() = followHiddenAmounts(object : ContextWrapper(app) {
        override fun sendBroadcast(intent: Intent) { broadcasts += intent }
    })

    private fun texts(view: View): String = when (view) {
        is TextView -> view.text.toString()
        is ViewGroup -> (0 until view.childCount).joinToString("\n") { texts(view.getChildAt(it)) }
        else -> ""
    }

    private fun RemoteViews.texts() = texts(apply(app, FrameLayout(app)))

    @Test
    fun cardAndStackPagesHideEveryAmountAndShowThemAgain() {
        for (hides in listOf(false, true, false)) {
            PrivateThings.hidesAmounts = hides
            val data = CampusCardWidgetUpdater.loadContent(app)
            val pages = listOf(
                CampusCardWidgetUpdater.buildContent(app, data),
                CampusCardWidgetUpdater.buildStackPage(app, data, height = 135f, scale = 1f),
                // 矮的那种把三餐并进「今日消费」一行
                CampusCardWidgetUpdater.buildStackPage(app, data, height = 90f, scale = 1f),
            )
            for (page in pages) {
                val text = page.texts()
                for (amount in amounts) assertEquals("$amount / $text", !hides, amount in text)
                assertTrue("更新时间照常显示", "11:37" in text)
            }
        }
    }

    @Test
    fun smartCardHidesBalanceAndSpendingAndShowsThemAgain() {
        for (hides in listOf(false, true, false)) {
            PrivateThings.hidesAmounts = hides
            val card = SmartArbiter.card(SmartWidgetUpdater.factsOf(app, today.atTime(LocalTime.NOON))).toString()
            for (amount in listOf("42.50", "18.25")) assertEquals(card, !hides, amount in card)
        }
    }

    @Test
    fun changingTheSettingRedrawsWidgetsRightAway() {
        val id = 7
        val widgets = shadowOf(AppWidgetManager.getInstance(app))
        widgets.addBoundWidget(id, AppWidgetProviderInfo().apply {
            provider = ComponentName(app, CampusCardWidgetProvider::class.java)
        })
        follow()

        fun awaitBalance(shown: Boolean) {
            val deadline = System.nanoTime() + 20_000_000_000L
            fun text() = widgets.getViewFor(id)?.let(::texts).orEmpty()
            while (System.nanoTime() < deadline && (text().isEmpty() || ("42.50" in text()) != shown)) Thread.sleep(20)
            assertTrue("小组件没有重画", text().isNotEmpty())
            assertEquals(shown, "42.50" in text())
        }
        PrivateThings.hidesAmounts = true
        awaitBalance(shown = false)
        PrivateThings.hidesAmounts = false
        awaitBalance(shown = true)

        assertEquals(List(2) { SmartWidgetUpdater.ACTION_REFRESH }, broadcasts.map { it.action })
        assertTrue(broadcasts.all { it.getBooleanExtra(SmartWidgetUpdater.EXTRA_REDRAW_ONLY, false) })
    }

    @Test
    fun screenReaderSaysHiddenInsteadOfDots() {
        for (hides in listOf(true, false)) {
            PrivateThings.hidesAmounts = hides
            val data = CampusCardWidgetUpdater.loadContent(app)
            val balance = CampusCardWidgetUpdater.buildContent(app, data).apply(app, FrameLayout(app))
                .findViewById<TextView>(R.id.widget_card_balance)
            val expected = if (hides) CommonStrings.current.amountHidden else balance.text.toString()
            assertEquals(expected, balance.contentDescription.toString())
        }
    }

    private val stored get() = app.getSharedPreferences("privacy_veil_prefs", Context.MODE_PRIVATE)

    /** 本次运行里先关掉过开关，再导入一份打开的。 */
    @Test
    fun importingAHiddenSettingWinsOverTheValueToggledInThisRun() {
        PrivateThings.hidesAmounts = true
        PrivateThings.hidesAmounts = false
        follow()
        val entries = StoreArchive.export(
            accounts = emptyList(), createdBy = "android-test", appVersion = "test",
            stores = listOf(StoreSnapshot("privacy_veil_prefs", mapOf("amounts" to StoreValue.B(true)), mapOf("amounts" to 10L))),
            files = emptyList(), options = ExportOptions(now = { 10L }),
        )
        val target = AppArchiveImportTarget(
            prefsOf = { app.getSharedPreferences(it, Context.MODE_PRIVATE) },
            storeBackend = AndroidPrefsBackend({ stored }, { listOf("privacy_veil_prefs") }, { mapOf("amounts" to 1L) }),
            files = null,
        )
        val planned = AppArchiveImport.plan(
            File(app.cacheDir, "archive"), entries, ArchiveImportMode.MERGE, File(app.cacheDir, "ledger"), { target },
        ) as AppArchivePlanOutcome.Planned
        assertTrue(AppArchiveUx.finishImport(app, planned) is ArchiveImportOutcome.Imported)

        assertTrue(PrivateThings.hidesAmounts)
        assertEquals(listOf(SmartWidgetUpdater.ACTION_REFRESH), broadcasts.map { it.action })
    }

    @Test
    fun syncRereadsTheSettingOnlyWhenItChangedLocalData() {
        PrivateThings.hidesAmounts = false
        follow()
        stored.edit().putBoolean("amounts", true).commit()
        val engine = AppArchiveUx.createAndroidSyncEngine(app, WebDavSyncStore(keyValueStore("sync"), keyValueStore("sync_login")))
        for (applied in 0..1) {
            engine.onOutcome(SyncOutcome.Synced(rev = 1L, uploaded = true, appliedKeys = applied, deletedKeys = 0, appliedFiles = 0))
            assertEquals(applied == 1, PrivateThings.hidesAmounts)
            assertEquals(applied, broadcasts.size)
        }
    }
}
