package com.xjtu.toolbox.desktop

import androidx.compose.foundation.layout.Column
import io.github.dzhz.ui.controls.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xjtu.toolbox.archive.sync.SyncOutcome
import com.xjtu.toolbox.demo.rememberGuestSettingsHost
import com.xjtu.toolbox.demo.withDemoCapabilities
import com.xjtu.toolbox.desktop.archive.DesktopArchiveHost
import com.xjtu.toolbox.platform.dataRootOverride
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.platform.wipeSecureStore
import com.xjtu.toolbox.settings.ChangelogEntry
import com.xjtu.toolbox.settings.DataPrivacySections
import com.xjtu.toolbox.settings.ScheduleSourceOption
import com.xjtu.toolbox.settings.SettingsDestination
import com.xjtu.toolbox.settings.SettingsHost
import com.xjtu.toolbox.settings.SettingsRow
import com.xjtu.toolbox.settings.SettingsScreen
import com.xjtu.toolbox.settings.SettingsStore
import io.github.dzhz.ui.adaptive.LocalIsWideLayout
import io.github.dzhz.ui.platform.UiStore
import com.xjtu.toolbox.ui.PrivateThings
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import java.nio.file.Files
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** 验证一级「数据与隐私」组、未登录态透传与演示态隔离（#1236）。 */
@OptIn(ExperimentalComposeUiApi::class)
class SettingsDataPrivacyEntryJvmTest {

    private val sentinel = "测试数据隐私占位项"

    private fun withTempStore(block: (SettingsStore) -> Unit) {
        val root = Files.createTempDirectory("xjtu-settings-privacy-test").toFile()
        dataRootOverride = root
        wipeSecureStore(SettingsStore.APP_SETTINGS_FILE)
        try {
            block(SettingsStore(secureKeyValueStore(SettingsStore.APP_SETTINGS_FILE)))
        } finally {
            wipeSecureStore(SettingsStore.APP_SETTINGS_FILE)
            dataRootOverride = null
            root.deleteRecursively()
        }
    }

    private fun fakeHost(
        dataPrivacySection: (@Composable () -> Unit)? = { Text(sentinel) },
        developerPage: (@Composable (onBack: () -> Unit) -> Unit)? = null,
        developerOptionsEnabled: Boolean = false,
    ): SettingsHost = object : SettingsHost {
        override val versionText = "v0.0.0-test"
        override val honoredRows = setOf(SettingsRow.DARK_MODE, SettingsRow.NAV_STYLE)
        override val changelog = emptyList<ChangelogEntry>()
        override val scheduleSourceOptions = emptyList<ScheduleSourceOption>()
        override val noticeSection: (@Composable () -> Unit)? = null
        override val dataPrivacySection = dataPrivacySection
        override val updateSection: (@Composable () -> Unit)? = null
        override val onNetworkModeChanged: (() -> Unit)? = null
        override val onOpenUrl: (String) -> Unit = {}
        override val developerPage = developerPage
        override val developerOptionsEnabled = developerOptionsEnabled
    }

    private fun flatten(node: SemanticsNode): List<SemanticsNode> =
        listOf(node) + node.children.flatMap(::flatten)

    private fun nodes(scene: ImageComposeScene): List<SemanticsNode> =
        scene.semanticsOwners.flatMap {
            flatten(it.rootSemanticsNode) + flatten(it.unmergedRootSemanticsNode)
        }

    private fun SemanticsNode.texts(): List<String> =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private fun hasText(scene: ImageComposeScene, text: String): Boolean =
        nodes(scene).any { n -> n.texts().any { text in it } }

    private fun textTop(scene: ImageComposeScene, exact: String): Float? =
        nodes(scene).firstOrNull { exact in it.texts() }?.boundsInRoot?.top

    private fun click(scene: ImageComposeScene, label: String): Boolean {
        val target = scene.semanticsOwners.flatMap { flatten(it.rootSemanticsNode) }.firstOrNull {
            it.config.getOrNull(SemanticsActions.OnClick) != null &&
                (label in it.texts() || label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty())
        } ?: return false
        return target.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() ?: false
    }

    private fun runScene(
        frames: Int = 8,
        width: Int = 520,
        wide: Boolean = false,
        onFrame: ((Int, ImageComposeScene) -> Unit)? = null,
        content: @Composable () -> Unit,
    ) {
        val owner = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        val scene = onEdt {
            ImageComposeScene(width = width, height = 900, density = Density(1f)) {
                CompositionLocalProvider(
                    LocalViewModelStoreOwner provides owner,
                    LocalIsWideLayout provides wide,
                ) {
                    XJTUToolBoxTheme(darkModeOverride = "light") { content() }
                }
            }
        }
        try {
            onEdt { scene.render(0L) }
            repeat(frames) { i ->
                Thread.sleep(100)
                onEdt {
                    onFrame?.invoke(i, scene)
                    scene.render((i + 1) * 150_000_000L)
                }
            }
        } finally {
            onEdt { scene.close() }
        }
    }

    @Test
    fun `桌面端分开本地存档与云端备份且不显示空分组`() = withTempStore {
        runScene(frames = 2, onFrame = { _, scene ->
            val rows = listOf("本地数据", "导出数据存档", "导入数据存档", "云端备份", "WebDAV 云端备份")
            val positions = rows.map { assertNotNull(textTop(scene, it), "缺少 $it") }
            assertTrue(positions.zipWithNext().all { (a, b) -> a < b })
            assertFalse(hasText(scene, "单项导入与导出"))
            assertFalse(hasText(scene, "隐私与诊断"))
        }) {
            Column { DesktopDataPrivacySection() }
        }
    }

    @Test
    fun `可选分组独立显示且不需要云端备份`() {
        runScene(frames = 2, onFrame = { _, scene ->
            val rows = listOf("本地数据", "缓存", "单项导入与导出", "偏好", "隐私与诊断", "考场")
            val positions = rows.map { assertNotNull(textTop(scene, it), "缺少 $it") }
            assertTrue(positions.zipWithNext().all { (a, b) -> a < b })
            assertFalse(hasText(scene, "云端备份"))
        }) {
            Column {
                DataPrivacySections(
                    localData = { Text("缓存") },
                    individual = { Text("偏好") },
                    privacy = { Text("考场") },
                )
            }
        }
    }

    @Test
    fun `关闭小岱后仍可从设置重新启用并进入模型与工具`() = withTempStore { store ->
        val host = object : SettingsHost by fakeHost() {
            override val supportsAgentToggle = true
            override val agentModelPage: @Composable (String, () -> Unit) -> Unit = { title, _ ->
                Text("$title 详情")
            }
        }
        for (width in listOf(420, 850)) {
            store.agentEnabled = false
            runScene(width = width, wide = width > 600, frames = 24, onFrame = { frame, scene ->
                when (frame) {
                    2 -> assertTrue(click(scene, "通用"))
                    6 -> assertFalse(hasText(scene, "启用小岱"))
                    7 -> if (width == 420) assertTrue(click(scene, "返回"))
                    11 -> assertTrue(click(scene, "小岱"))
                    15 -> {
                        assertTrue(hasText(scene, "随时可以在这里重新启用"))
                        assertFalse(click(scene, "模型与工具"))
                        assertTrue(click(scene, "启用小岱"))
                    }
                    17 -> {
                        assertTrue(store.agentEnabled)
                        assertTrue(click(scene, "模型与工具"))
                    }
                    22 -> assertTrue(hasText(scene, "模型与工具 详情"))
                }
            }) {
                SettingsScreen(store = store, host = host, onBack = {})
            }
        }
    }


    @Test
    fun `在设置里改隐藏余额和成绩会通知小组件刷新`() = withTempStore { store ->
        val before = PrivateThings.hidesAmounts
        val seen = mutableListOf<Boolean>()
        try {
            PrivateThings.hidesAmounts = false
            PrivateThings.onHidesAmountsChanged = { seen += PrivateThings.hidesAmounts }
            runScene(frames = 12, onFrame = { frame, scene ->
                when (frame) {
                    2 -> assertTrue(click(scene, "通用"))
                    8, 10 -> assertTrue(click(scene, "隐藏余额和成绩"))
                }
            }) { SettingsScreen(store = store, host = fakeHost(), onBack = {}) }
            assertEquals(listOf(true, false), seen)
        } finally {
            PrivateThings.onHidesAmountsChanged = {}
            PrivateThings.hidesAmounts = before
        }
    }

    @Test
    fun `同步改了本机数据后重读隐藏余额和成绩`() = withTempStore {
        val before = PrivateThings.hidesAmounts
        try {
            PrivateThings.hidesAmounts = false
            UiStore.open("privacy_veil_prefs").putBoolean("amounts", true)
            val engine = DesktopArchiveHost.createDesktopSyncEngine(DesktopArchiveHost.createDesktopSyncStore())
            engine.onOutcome(SyncOutcome.Synced(rev = 1L, uploaded = true, appliedKeys = 1, deletedKeys = 0, appliedFiles = 0))
            assertTrue(PrivateThings.hidesAmounts)
        } finally {
            PrivateThings.hidesAmounts = before
        }
    }

    @Test
    fun `模型密钥入口打开模型设置页`() = withTempStore { store ->
        val host = object : SettingsHost by fakeHost() {
            override val supportsAgentToggle = true
            override val agentModelPage: @Composable (String, () -> Unit) -> Unit = { title, _ ->
                Text("$title 详情")
            }
        }
        try {
            runScene(frames = 10, onFrame = { frame, scene ->
                if (frame == 2) SettingsDestination.pending.value = SettingsDestination.AGENT_MODEL
                if (frame == 9) {
                    assertTrue(hasText(scene, "模型与工具 详情"))
                    assertNull(SettingsDestination.pending.value)
                }
            }) { SettingsScreen(store = store, host = host, onBack = {}) }
        } finally {
            SettingsDestination.pending.value = null
        }
    }

    private fun openGroupAndCheck(
        store: SettingsStore,
        host: SettingsHost,
        group: String,
    ): Pair<Boolean, Boolean> {
        var clicked = false
        var hasSentinel = false
        var hasVersion = false
        runScene(
            frames = 14,
            onFrame = { frame, scene ->
                if (frame >= 2 && !clicked) clicked = click(scene, group)
                else if (clicked && frame >= 10) {
                    hasSentinel = hasText(scene, sentinel)
                    hasVersion = hasText(scene, "版本号")
                }
            },
        ) {
            SettingsScreen(store = store, host = host, onBack = {})
        }
        assertTrue(clicked, "未点到设置组「$group」")
        return hasSentinel to hasVersion
    }

    @Test
    fun `SettingsScreen 将数据与隐私作为独立一级组且关于内不再渲染该内容`() = withTempStore { store ->
        val host = fakeHost(developerPage = { _ -> }, developerOptionsEnabled = true)
        var privacyTop: Float? = null
        var aboutTop: Float? = null
        var devTop: Float? = null
        runScene(
            frames = 4,
            onFrame = { frame, scene ->
                if (frame == 2) {
                    privacyTop = textTop(scene, "数据与隐私")
                    aboutTop = textTop(scene, "关于")
                    devTop = textTop(scene, "开发者选项")
                }
            },
        ) {
            SettingsScreen(store = store, host = host, onBack = {})
        }
        val p = assertNotNull(privacyTop, "缺少一级「数据与隐私」")
        val a = assertNotNull(aboutTop, "缺少「关于」")
        val d = assertNotNull(devTop, "缺少「开发者选项」")
        assertTrue(p < a && a < d, "组顺序应为 数据与隐私 < 关于 < 开发者选项，实际 $p/$a/$d")

        val (privacyHasSentinel, privacyHasVersion) = openGroupAndCheck(store, host, "数据与隐私")
        assertTrue(privacyHasSentinel, "「数据与隐私」应渲染 dataPrivacySection")
        assertFalse(privacyHasVersion, "「数据与隐私」不应渲染版本号")

        val (aboutHasSentinel, aboutHasVersion) = openGroupAndCheck(store, host, "关于")
        assertTrue(aboutHasVersion, "「关于」应保留版本号")
        assertFalse(aboutHasSentinel, "「关于」不应再渲染 dataPrivacySection")
    }

    @Test
    fun `dataPrivacySection 为空或经过 withDemoCapabilities 后省略数据与隐私组`() = withTempStore { store ->
        val demoHost = fakeHost().withDemoCapabilities()
        assertNull(demoHost.dataPrivacySection, "withDemoCapabilities 必须隔离 dataPrivacySection")

        var privacyShown = false
        var aboutShown = false
        runScene(
            frames = 4,
            onFrame = { frame, scene ->
                if (frame == 2) {
                    privacyShown = hasText(scene, "数据与隐私")
                    aboutShown = hasText(scene, "关于")
                }
            },
        ) {
            SettingsScreen(store = store, host = demoHost, onBack = {})
        }
        assertFalse(privacyShown, "dataPrivacySection 为 null 时应省略「数据与隐私」")
        assertTrue(aboutShown, "「关于」应保留")
    }

    @Test
    fun `rememberGuestSettingsHost 保留传入的 dataPrivacySection 而演示态隔离为 null`() {
        val customSection: @Composable () -> Unit = { Text(sentinel) }
        var defaultGuest: SettingsHost? = null
        var guestWithSection: SettingsHost? = null
        var demoFromGuest: SettingsHost? = null

        runScene(frames = 2) {
            defaultGuest = rememberGuestSettingsHost("v1.0")
            guestWithSection = rememberGuestSettingsHost("v1.0", dataPrivacySection = customSection)
            demoFromGuest = guestWithSection?.withDemoCapabilities()
        }

        assertNull(assertNotNull(defaultGuest).dataPrivacySection)
        assertSame(customSection, assertNotNull(guestWithSection).dataPrivacySection)
        assertNull(assertNotNull(demoFromGuest).dataPrivacySection)
    }

    @Test
    fun `移除数据与隐私组后窄屏与宽屏均保持打开关于`() = withTempStore { store ->
        listOf(false, true).forEach { wide ->
            var showPrivacy by mutableStateOf(true)
            var clicked = false
            var keptAbout = false
            runScene(
                frames = 14,
                width = if (wide) 900 else 520,
                wide = wide,
                onFrame = { frame, scene ->
                    if (frame >= 2 && !clicked) clicked = click(scene, "关于")
                    else if (frame == 7) showPrivacy = false
                    else if (frame >= 11) keptAbout = hasText(scene, "版本号") && !hasText(scene, sentinel)
                },
            ) {
                val section: (@Composable () -> Unit)? = if (showPrivacy) ({ Text(sentinel) }) else null
                SettingsScreen(
                    store = store,
                    host = fakeHost(dataPrivacySection = section, developerPage = { _ -> }, developerOptionsEnabled = true),
                    onBack = {},
                )
            }
            assertTrue(clicked, "wide=$wide 未点到「关于」")
            assertTrue(keptAbout, "wide=$wide 移除「数据与隐私」后应仍停留在「关于」")
        }
    }
}

private fun <T> onEdt(block: () -> T): T {
    var result: T? = null
    var failure: Throwable? = null
    SwingUtilities.invokeAndWait {
        try {
            result = block()
        } catch (t: Throwable) {
            failure = t
        }
    }
    failure?.let { throw it }
    @Suppress("UNCHECKED_CAST")
    return result as T
}
