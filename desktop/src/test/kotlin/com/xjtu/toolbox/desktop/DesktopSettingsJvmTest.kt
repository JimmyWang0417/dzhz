package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.platform.dataRootOverride
import com.xjtu.toolbox.platform.wipeSecureStore
import com.xjtu.toolbox.settings.SettingsRow
import com.xjtu.toolbox.settings.SettingsStore
import java.io.File
import java.nio.file.Files
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 设置（`AppRoute.Settings`）在桌面端的装配验收。 */
class DesktopSettingsJvmTest {

    private lateinit var dataRoot: File

    private fun withTempDataRoot(block: () -> Unit) {
        dataRoot = Files.createTempDirectory("xjtu-desktop-settings-test").toFile()
        dataRootOverride = dataRoot
        wipeSecureStore(SettingsStore.APP_SETTINGS_FILE)
        try {
            block()
        } finally {
            dataRootOverride = null
        }
    }

    @Test
    fun `设置项真落盘：键名与 app 那份 app_settings 逐字相同，重开还是同一份值`() = withTempDataRoot {
        val file = File(dataRoot, "app_settings.properties")
        val store = SettingsStore(secureKeyValueStore(SettingsStore.APP_SETTINGS_FILE))

        assertEquals(SettingsStore.DARK_MODE_SYSTEM, store.darkMode, "深色模式默认跟随系统")
        assertTrue(!store.dynamicColor, "取色默认关")
        assertEquals(SettingsStore.NAV_STYLE_FLOATING, store.navBarStyle, "界面风格默认玻璃")
        assertEquals(SettingsStore.TAB_KEY_SCHEDULE, SettingsStore.normalizeDefaultTab(store.defaultTab), "默认启动 Tab 是日程（规范化之后）")
        assertEquals(SettingsStore.NETWORK_AUTO, store.networkMode, "连接模式默认自动检测")
        assertTrue(store.scheduleAttendanceBadge, "考勤角标默认开")
        assertTrue(store.showQuickActions, "常用功能默认显示")
        assertEquals(SettingsStore.SCHEDULE_SOURCE_JWXT, store.scheduleSource, "课表来源默认教务")

        store.darkMode = SettingsStore.DARK_MODE_DARK
        store.dynamicColor = true
        store.navBarStyle = SettingsStore.NAV_STYLE_CLASSIC

        assertTrue(file.exists(), "落盘文件应当真的建出来：${file.absolutePath}")
        val props = Properties().apply { file.inputStream().use { load(it) } }
        assertEquals("dark", props.getProperty("dark_mode"))
        assertEquals("true", props.getProperty("dynamic_color"))
        assertEquals("classic", props.getProperty("nav_bar_style"))

        val anotherRoot = Files.createTempDirectory("xjtu-desktop-settings-again").toFile()
        file.copyTo(File(anotherRoot, file.name))
        dataRootOverride = anotherRoot
        val reopened = SettingsStore(secureKeyValueStore(SettingsStore.APP_SETTINGS_FILE))
        assertEquals(SettingsStore.DARK_MODE_DARK, reopened.darkMode)
        assertTrue(reopened.dynamicColor)
        assertEquals(SettingsStore.NAV_STYLE_CLASSIC, reopened.navBarStyle)
    }

    @Test
    fun `桌面宿主的如实降级：只声明真会照办的行，没有的行与组是 null`() {
        var ticked = 0
        var networkChanged = 0
        val host = DesktopSettingsHost(notifyAppearanceChanged = { ticked++ }, notifyNetworkModeChanged = { networkChanged++ })

        assertEquals(
            SettingsRow.entries.toSet() - SettingsRow.HAPTICS - SettingsRow.BROWSER_DARK - SettingsRow.CHANNEL_BANNER,
            host.honoredRows,
            "只有触感反馈、内置浏览器深色与预览频道横幅在桌面没有载体",
        )
        assertNotNull(host.noticeSection, "桌面有系统通知通道与进程内排程（DesktopNoticeSection），整组要画")
        assertTrue("提醒" !in host.gapNote, "提醒已接上，不该再出现在「桌面缺哪些设置」里")
        assertNotNull(host.dataPrivacySection, "导出 / 导入数据存档两行")
        assertNotNull(host.updateSection, "桌面有自己的「检查更新」组（DesktopUpdateSection），不走 APK 安装")
        assertEquals(
            listOf("jwxt", "attendance", "js"),
            host.scheduleSourceOptions.map { it.key },
            "课表来源与手机同一份候选（取数走 ScheduleSourceRouter，读同一个键）",
        )
        assertTrue(host.changelog.isNotEmpty(), "更新日志随包带上 AppChangelog.kt 解析而来")
        assertTrue(host.changelog.first().version.startsWith("v"))
        assertTrue(host.bottomBarRules.agentTab, "桌面没有悬浮球，小岱固定占一格")
        assertTrue(host.versionText.startsWith("v"), "版本号那一行照旧画（桌面包的版本）")

        host.onAppearanceChanged()
        assertEquals(1, ticked, "外观改完要戳一下外壳（它据此重读主题偏好）")
        host.onNetworkModeChanged!!.invoke()
        assertEquals(1, networkChanged, "连接模式改完要重新判校内外")
    }
}
