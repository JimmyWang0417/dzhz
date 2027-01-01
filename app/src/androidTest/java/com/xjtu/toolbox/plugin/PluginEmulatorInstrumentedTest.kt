package com.xjtu.toolbox.plugin

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.plugin.api.UiButtonNode
import com.xjtu.toolbox.plugin.api.UiCollapsibleNode
import com.xjtu.toolbox.plugin.api.UiColumnNode
import com.xjtu.toolbox.plugin.api.UiConfirmActionNode
import com.xjtu.toolbox.plugin.api.UiCountdownNode
import com.xjtu.toolbox.plugin.api.UiDebouncedFieldNode
import com.xjtu.toolbox.plugin.api.UiKeyedNode
import com.xjtu.toolbox.plugin.api.UiSliderNode
import com.xjtu.toolbox.plugin.api.UiTextNode
import io.github.dzhz.ui.theme.DzhzTheme
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PluginEmulatorInstrumentedTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
    }

    @After
    fun tearDown() {
        AppLocale.overrideForTest(null)
    }

    @Test
    fun renderUiPrimitivesWithChineseInputAndCaptureScreenshot() {
        val actions = mutableListOf<Pair<String, String?>>()
        val tree = UiColumnNode(
            children = listOf(
                UiCountdownNode(
                    endsAtMs = System.currentTimeMillis() + 90_000L,
                    durationMs = 120_000L,
                    pausedRemainingMs = 90_000L,
                    label = "距下课",
                    showProgress = true,
                ),
                UiDebouncedFieldNode(
                    label = "搜索课程",
                    value = "",
                    actionId = "search_course",
                    hint = "输入中文或拼音",
                    debounceMs = 200,
                ),
                UiCollapsibleNode(
                    title = "展开详情",
                    summary = "点击展开更多信息",
                    child = UiTextNode("折叠详情内容"),
                    expandedByDefault = false,
                ),
                UiConfirmActionNode(
                    child = UiButtonNode(label = "删除缓存", actionId = "delete_cache"),
                    actionId = "delete_cache",
                    title = "确认删除",
                    message = "删除后需要重新加载",
                    confirmLabel = "确认",
                    destructive = true,
                ),
                UiKeyedNode(
                    key = "emulator-key-1",
                    child = UiTextNode("稳定键值节点"),
                ),
                UiSliderNode(
                    label = "提醒提前量",
                    value = 20f,
                    min = 5f,
                    max = 60f,
                    step = 5f,
                    actionId = "lead_minutes",
                    unit = "分钟",
                ),
            ),
            spacingDp = 12,
        )

        compose.setContent {
            DzhzTheme {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                ) {
                    PluginUiTree(
                        node = tree,
                        onAction = { id, value -> actions += id to value },
                    )
                }
            }
        }

        compose.onNodeWithText("距下课").assertIsDisplayed()
        compose.onNodeWithText("01:30").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performScrollTo().performTextInput("高等数学")
        compose.waitUntil(timeoutMillis = 3_000L) {
            actions.any { it.first == "search_course" && it.second == "高等数学" }
        }

        compose.onAllNodesWithText("折叠详情内容").assertCountEquals(0)
        compose.onNodeWithText("展开详情").performScrollTo().performClick()
        compose.onNodeWithText("折叠详情内容").performScrollTo().assertIsDisplayed()

        saveScreenshot("android-emulator-ui-primitives.png")
    }

    @Test
    fun renderPluginsThreeTabsSubscriptionsAndCaptureScreenshot() {
        Log.i(TAG, "stage=compose_plugins")
        compose.setContent {
            DzhzTheme {
                PluginsPage(
                    onBack = {},
                    onOpenDetail = {},
                    demo = true,
                )
            }
        }

        compose.waitForIdle()
        Log.i(TAG, "stage=plugins_idle")
        compose.onNodeWithText(AppStrings.current.pluginsTabInstalled).assertIsDisplayed()
        compose.onNodeWithText(AppStrings.current.pluginsTabSubscriptions).assertIsDisplayed()
        compose.onNodeWithText(AppStrings.current.pluginsTabMarket).assertIsDisplayed()

        Log.i(TAG, "stage=select_subscriptions")
        compose.onNodeWithText(AppStrings.current.pluginsTabSubscriptions).performClick()
        compose.mainClock.advanceTimeBy(600L)
        compose.waitForIdle()
        Thread.sleep(500L)
        compose.onNodeWithText(AppStrings.current.pluginsSubEmptyTitle).assertIsDisplayed()

        Log.i(TAG, "stage=capture_subscriptions")
        saveScreenshot("android-emulator-plugins-subscriptions.png")
        Log.i(TAG, "stage=subscriptions_saved")
    }

    @Test
    fun verifyAndroidCapabilityBridgeAndFourForgeRepoParser() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val env = PluginMarket.androidHostEnvironment()
        assertEquals("android", env.platform)
        assertEquals(88, PluginCapabilityMatrix.ALL_CAPABILITY_IDS.size)
        assertEquals(setOf("core.ui", "core.pkg_file"), env.supportedCapabilitiesFor("dex"))
        val dex = MarketEntry(
            id = "com.example.emu",
            name = "Demo",
            summary = "",
            isWeb = false,
            version = "1.0",
            author = "Test",
            download = "https://example.com/demo.zip",
            sha256 = "1".repeat(64),
            requiredCapabilities = listOf("core.ui", "core.pkg_file"),
        )
        assertEquals("dex", PluginMarket.resolveDownloadArtifact(dex).runtime)
        val unsupported = dex.copy(requiredCapabilities = listOf("cap.agent_handoff"))
        assertEquals("missing_capability", PluginMarket.incompatibility(unsupported)?.reasonCode)
        assertTrue(runCatching { PluginMarket.resolveDownloadArtifact(unsupported) }.exceptionOrNull() is java.io.IOException)

        // Exercise the standalone shared host separately from the production DEX v2 entry point.
        val host = PluginV3AndroidBridge.createCapabilityHost(context = context)
        host.registerPlugin(
            PluginCapabilityGrant(
                pluginId = "com.example.emu",
                versionCode = 1,
                generation = 1L,
                requiredCapabilities = PluginCapabilityMatrix.ALL_CAPABILITY_IDS,
                optionalCapabilities = emptySet(),
                grantedCapabilities = PluginCapabilityMatrix.ALL_CAPABILITY_IDS,
                deniedCapabilities = emptySet(),
            ),
        )
        val call = PluginCapabilityCall(
            pluginId = "com.example.emu",
            versionCode = 1,
            generation = 1L,
            sessionId = "emu-session",
            inUserGesture = true,
        )

        val campusTime = Json.parseToJsonElement(host.invoke(call, "core.campus_time", "now", "{}")).jsonObject
        assertTrue(campusTime.getValue("ok").jsonPrimitive.boolean)
        assertEquals("Asia/Shanghai", campusTime.getValue("timeZoneId").jsonPrimitive.content)

        val pinyin = Json.parseToJsonElement(
            host.invoke(call, "cap.pinyin_search", "match", """{"text":"高等数学","query":"gdsx"}"""),
        ).jsonObject
        assertTrue(pinyin.getValue("ok").jsonPrimitive.boolean)
        assertTrue(pinyin.getValue("matched").jsonPrimitive.boolean)

        val webvpn = Json.parseToJsonElement(
            host.invoke(call, "cap.webvpn_url", "encode", """{"url":"https://ehall.xjtu.edu.cn/"}"""),
        ).jsonObject
        assertTrue(webvpn.getValue("ok").jsonPrimitive.boolean)
        assertTrue(webvpn.getValue("isWebVpn").jsonPrimitive.boolean)

        val walkingRoute = Json.parseToJsonElement(
            host.invoke(call, "cap.campus_map", "route", """{"from":"主楼A","to":"钱学森图书馆"}"""),
        ).jsonObject
        assertTrue(walkingRoute.getValue("ok").jsonPrimitive.boolean)
        assertTrue(walkingRoute.getValue("distanceMeters").jsonPrimitive.int > 0)
        assertTrue(walkingRoute.getValue("walkMinutes").jsonPrimitive.int >= 1)

        val gh = PluginRepoUrlParser.parse("https://github.com/xjtu-dzhz/dzhz-plugin-template/releases/tag/v1.0.0")
        assertEquals(RepoForge.GITHUB, gh.forge)
        assertEquals("xjtu-dzhz/dzhz-plugin-template", gh.projectPath)

        val gitee = PluginRepoUrlParser.parse("https://gitee.com/alice/my-plugin.git")
        assertEquals(RepoForge.GITEE, gitee.forge)
        assertEquals("alice/my-plugin", gitee.projectPath)

        val gitcode = PluginRepoUrlParser.parse("https://gitcode.com/alice/my-plugin/tree/main")
        assertEquals(RepoForge.GITCODE, gitcode.forge)
        assertEquals("alice/my-plugin", gitcode.projectPath)

        val gitlab = PluginRepoUrlParser.parse("https://gitlab.com/xjtu/clubs/dzhz/pomodoro/-/releases/v1.0.0")
        assertEquals(RepoForge.GITLAB, gitlab.forge)
        assertEquals("xjtu/clubs/dzhz/pomodoro", gitlab.projectPath)

        val xjtuGit = PluginRepoUrlParser.parse("https://git.xjtu.edu.cn/clubs/dzhz/pomodoro")
        assertEquals(RepoForge.CUSTOM_FORGE, xjtuGit.forge)
        assertEquals("git.xjtu.edu.cn", xjtuGit.displayBadge)
        assertEquals("clubs/dzhz/pomodoro", xjtuGit.projectPath)
        assertEquals(RepoApiProtocol.AUTO, xjtuGit.protocol)

        val codeberg = PluginRepoUrlParser.parse("https://codeberg.org/dzhz/pomodoro")
        assertEquals(RepoForge.CODEBERG, codeberg.forge)
        assertEquals("Codeberg", codeberg.displayBadge)
        assertEquals("dzhz/pomodoro", codeberg.projectPath)
        assertEquals(RepoApiProtocol.GITEA_V1, codeberg.protocol)

        val manifest = PluginRepoUrlParser.parse("https://plugins.example.org/dzhz/dzhz.plugin-release.json")
        assertEquals(RepoForge.DIRECT_MANIFEST, manifest.forge)
        assertEquals("plugins.example.org", manifest.displayBadge)
        assertEquals("dzhz/dzhz.plugin-release.json", manifest.projectPath)
        assertEquals(RepoApiProtocol.DIRECT_MANIFEST, manifest.protocol)
    }

    private fun saveScreenshot(filename: String) {
        compose.waitForIdle()
        Thread.sleep(250L)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        assertNotNull("Expected non-null screenshot for $filename", bitmap)
        val context = instrumentation.targetContext
        val primaryDir = File(context.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        val primaryFile = File(primaryDir, filename)
        primaryFile.outputStream().use { out ->
            assertTrue(bitmap!!.compress(Bitmap.CompressFormat.PNG, 100, out))
        }
        Log.i(TAG, "Saved emulator screenshot: ${primaryFile.absolutePath}")

        runCatching {
            val downloadDir = File("/sdcard/Download/dzhz-plugin-screenshots").apply { mkdirs() }
            primaryFile.copyTo(File(downloadDir, filename), overwrite = true)
        }
    }

    private companion object {
        const val TAG = "PluginEmulatorTest"
    }
}
