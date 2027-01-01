package com.xjtu.toolbox.plugin

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.test.core.app.ApplicationProvider
import com.xjtu.toolbox.BuildConfig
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
import com.xjtu.toolbox.testing.ComposeTestApplication
import io.github.dzhz.ui.motion.LocalReducedEffects
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.IOException
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class, qualifiers = "w360dp-h800dp")
@LooperMode(LooperMode.Mode.PAUSED)
class PluginRobolectricSimulatorTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setLocale() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
    }

    @After
    fun clearLocale() {
        AppLocale.overrideForTest(null)
    }

    @Test
    fun rendersAllSixNewUiPrimitivesAndHandlesChineseInputAndInteractions() {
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
                    summary = "点击切换",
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
                    key = "stable-key-1",
                    child = UiTextNode("稳定键值节点"),
                ),
                UiSliderNode(
                    label = "提醒提前量",
                    value = 15f,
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
                CompositionLocalProvider(LocalReducedEffects provides true) {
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
        }

        // Countdown renders paused time
        compose.onNodeWithText("距下课").assertIsDisplayed()
        compose.onNodeWithText("01:30").assertIsDisplayed()

        // Keyed node & slider render
        compose.onNodeWithText("稳定键值节点").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("提醒提前量").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("15分钟").performScrollTo().assertIsDisplayed()

        // Debounced field accepts Chinese input and fires after debounce delay
        compose.onNode(hasSetTextAction()).performScrollTo().performTextInput("高等数学")
        compose.mainClock.advanceTimeBy(300L)
        compose.waitForIdle()
        assertTrue(
            "Expected debounced Chinese input action, got $actions",
            actions.any { it.first == "search_course" && it.second == "高等数学" },
        )

        // Collapsible toggles expand/collapse locally without emitting onAction
        val countBeforeToggle = actions.size
        compose.onAllNodesWithText("折叠详情内容").assertCountEquals(0)
        compose.onNodeWithText("展开详情").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("折叠详情内容").performScrollTo().assertIsDisplayed()
        assertEquals(countBeforeToggle, actions.size)
        compose.onNodeWithText("展开详情").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("折叠详情内容").assertCountEquals(0)
        assertEquals(countBeforeToggle, actions.size)

        // ConfirmAction opens RoundDialog and fires onAction only on confirm
        compose.onNodeWithText("删除缓存").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("确认删除").assertIsDisplayed()
        assertTrue(actions.none { it.first == "delete_cache" })
        compose.onNodeWithText("确认").performClick()
        compose.waitForIdle()
        assertEquals(1, actions.count { it.first == "delete_cache" && it.second == null })
    }

    @Test
    fun pluginsPageSwitchesAllThreeTabsAndOpensAddSubscriptionDialog() {
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    PluginsPage(
                        onBack = {},
                        onOpenDetail = {},
                        demo = true,
                    )
                }
            }
        }
        compose.waitForIdle()

        // Verify all 3 tabs exist
        compose.onNodeWithText(AppStrings.current.pluginsTabInstalled).assertIsDisplayed()
        compose.onNodeWithText(AppStrings.current.pluginsTabSubscriptions).assertIsDisplayed()
        compose.onNodeWithText(AppStrings.current.pluginsTabMarket).assertIsDisplayed()

        // Switch to 「我的订阅」
        compose.onNodeWithText(AppStrings.current.pluginsTabSubscriptions).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(AppStrings.current.pluginsSubEmptyTitle).assertIsDisplayed()

        // Open add-subscription dialog
        compose.onAllNodesWithText(AppStrings.current.pluginsSubAddBtn)[0].performClick()
        compose.waitForIdle()
        compose.onNodeWithText(AppStrings.current.pluginsSubAddDialogTitle).assertIsDisplayed()
        compose.onNodeWithText(AppStrings.current.pluginsSubUrlLabel).assertExists()

        // Dismiss dialog and switch to 「在线市场」
        compose.onNodeWithText("取消").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(AppStrings.current.pluginsTabMarket).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(AppStrings.current.pluginsSearchLabel).assertExists()
    }

    @Test
    fun androidMarketOnlyAdvertisesProductionDexCapabilities() {
        val env = PluginMarket.androidHostEnvironment()
        assertEquals("android", env.platform)
        assertEquals(BuildConfig.VERSION_CODE, env.hostVersionCode)
        assertEquals(setOf("dex", "web", "web-ui", "declarative"), env.supportedRuntimes)
        assertEquals(88, PluginCapabilityMatrix.ALL_CAPABILITY_IDS.size)
        assertEquals(setOf("core.ui", "core.pkg_file"), env.supportedCapabilitiesFor("dex"))
        assertFalse(env.jsEnabledByChannel)
        for (runtime in listOf("js", "web", "web-ui", "declarative")) {
            assertTrue(env.supportedCapabilitiesFor(runtime).isEmpty())
        }
    }

    @Test
    fun standaloneAndroidBridgeDispatchesWiredCallsAndRejectsUnconsumedDrafts() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<ComposeTestApplication>()
        val host = PluginV3AndroidBridge.createCapabilityHost(context = context)
        host.registerPlugin(
            PluginCapabilityGrant(
                pluginId = "com.example.sim",
                versionCode = 1,
                generation = 1L,
                requiredCapabilities = PluginCapabilityMatrix.ALL_CAPABILITY_IDS,
                optionalCapabilities = emptySet(),
                grantedCapabilities = PluginCapabilityMatrix.ALL_CAPABILITY_IDS,
                deniedCapabilities = emptySet(),
            ),
        )
        val call = PluginCapabilityCall(
            pluginId = "com.example.sim",
            versionCode = 1,
            generation = 1L,
            sessionId = "sim-session",
            inUserGesture = true,
        )

        val meta = Json.parseToJsonElement(host.invoke(call, "core.meta", "get", "{}")).jsonObject
        assertTrue(meta.getValue("ok").jsonPrimitive.boolean)
        assertEquals("android", meta.getValue("platform").jsonPrimitive.content)
        for (capability in listOf("cap.agent_handoff", "cap.custom_schedule_draft")) {
            assertFalse(host.hasCapability(call.pluginId, capability))
            val result = host.invoke(call, capability, "open", """{"prompt":"test","title":"test"}""")
            val response = Json.parseToJsonElement(result).jsonObject
            assertFalse(response.getValue("ok").jsonPrimitive.boolean)
            assertEquals("capability_unsupported", response.getValue("error").jsonPrimitive.content)
        }

        val time = Json.parseToJsonElement(host.invoke(call, "core.campus_time", "now", "{}")).jsonObject
        assertTrue(time.getValue("ok").jsonPrimitive.boolean)
        assertEquals("Asia/Shanghai", time.getValue("timeZoneId").jsonPrimitive.content)

        val pinyin = Json.parseToJsonElement(
            host.invoke(call, "cap.pinyin_search", "match", """{"text":"高等数学","query":"gdsx"}"""),
        ).jsonObject
        assertTrue(pinyin.getValue("ok").jsonPrimitive.boolean)
        assertTrue(pinyin.getValue("matched").jsonPrimitive.boolean)

        val vpn = Json.parseToJsonElement(
            host.invoke(call, "cap.webvpn_url", "encode", """{"url":"https://ehall.xjtu.edu.cn/"}"""),
        ).jsonObject
        assertTrue(vpn.getValue("ok").jsonPrimitive.boolean)
        assertTrue(vpn.getValue("isWebVpn").jsonPrimitive.boolean)

        val route = Json.parseToJsonElement(
            host.invoke(call, "cap.campus_map", "route", """{"from":"主楼A","to":"钱学森图书馆"}"""),
        ).jsonObject
        assertTrue(route.getValue("ok").jsonPrimitive.boolean)
        assertTrue(route.getValue("distanceMeters").jsonPrimitive.int > 0)
        assertTrue(route.getValue("walkMinutes").jsonPrimitive.int >= 1)
    }

    @Test
    fun subscriptionFetchRejectsLoopbackAndPrivateRedirects() = runBlocking {
        val blockedTargets = listOf(
            "https://127.0.0.1:8443/internal.json",
            "https://192.168.1.1/admin.json",
            "http://example.com/downgrade.json",
        )
        for (target in blockedTargets) {
            var calls = 0
            val client = OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .addInterceptor { chain ->
                    calls++
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(302)
                        .message("Found")
                        .header("Location", target)
                        .body("".toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()
            val error = runCatching {
                PluginV3AndroidBridge.fetchHttpsJsonWithClient(
                    client = client,
                    initialUrl = "https://github.com/org/repo/releases/latest",
                    accept = "application/json",
                )
            }.exceptionOrNull()
            assertTrue("Expected redirect to $target to fail", error is IllegalArgumentException)
            assertEquals("Must not follow unsafe redirect to $target", 1, calls)
        }
    }

    @Test
    fun subscriptionDnsValidatorRejectsPrivateAndMappedAddresses() {
        val blocked = listOf(
            "127.0.0.1",
            "0.0.0.0",
            "10.0.0.5",
            "100.64.0.1",
            "169.254.169.254",
            "172.16.0.10",
            "192.168.1.1",
            "240.0.0.1",
            "::1",
            "fc00::1",
            "::ffff:127.0.0.1",
        )
        for (ip in blocked) {
            val address = InetAddress.getByName(ip)
            assertFalse("Expected $ip to be rejected", PluginV3AndroidBridge.isPublicInetAddress(address))
            val error = runCatching {
                PluginV3AndroidBridge.validatePublicInetAddresses("example.com", listOf(address))
            }.exceptionOrNull()
            assertTrue("Expected IOException for $ip", error is IOException)
        }
        val publicAddr = InetAddress.getByName("93.184.216.34")
        assertTrue(PluginV3AndroidBridge.isPublicInetAddress(publicAddr))
        assertEquals(
            listOf(publicAddr),
            PluginV3AndroidBridge.validatePublicInetAddresses("example.com", listOf(publicAddr)),
        )
    }
}
