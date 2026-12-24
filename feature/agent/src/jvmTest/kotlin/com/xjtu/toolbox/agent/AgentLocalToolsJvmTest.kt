package com.xjtu.toolbox.agent

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * 「纯逻辑三件」（算术、功能引导、偏好读写）的共享实现验收：桌面与 serve 两端的工具层都是直接转调这几处，
 * 原先两个端各抄了一份逐字相同的断言（`DesktopAgentJvmTest` / `ServeAgentToolsTest`），现在只在这里钉一份；
 * 两端测试里只剩各自的落盘与装配。
 */
class AgentLocalToolsJvmTest {

    private val storeName = "agent_local_tools_test"

    @BeforeTest
    fun wipeBefore() = wipe()

    @AfterTest
    fun wipeAfter() = wipe()

    private fun wipe() {
        runCatching { keyValueStore(storeName).clear() }
    }

    /** 固定落到测试专用的那一个 store，不碰账号命名空间，也不做旧版迁移。 */
    private fun newMemory() = AgentMemory(storeOf = { keyValueStore(storeName) }, legacyStoreOf = null)

    private fun args(json: String): JsonObject = AppJson.parseToJsonElement(json).jsonObject

    @Test
    fun `算术：算得出就给等式，缺表达式给 missing_param`() {
        assertEquals("2*3+4 = 10", agentCalculate("2*3+4"))
        assertEquals("error: missing_param; param: expression", agentCalculate(""))
    }

    @Test
    fun `功能引导与校园指南能查到内容`() {
        assertTrue(APP_GUIDE.contains("App 功能与入口"))
        val canteen = runBlocking { campusGuideText("兴庆食堂", null, null) }
        assertTrue(canteen.contains("梧桐苑"), "校园指南没查到兴庆食堂：$canteen")
    }

    @Test
    fun `偏好：记下就进系统提示，删掉就没了，换一份 AgentMemory 读得回来`() {
        val memory = newMemory()

        assertEquals(
            "记住了：常在 = 兴庆\n当前偏好：常在 = 兴庆",
            memory.handleTool(args("""{"key":"常在","value":"兴庆"}""")),
        )
        assertTrue(memory.promptBlock().contains("- 常在：兴庆"), "偏好没进系统提示：${memory.promptBlock()}")
        assertEquals(
            "忘掉了「常在」。\n当前没有记住的偏好。",
            memory.handleTool(args("""{"key":"常在"}""")),
        )
        assertTrue(memory.promptBlock().isEmpty(), "删掉之后不该还在：${memory.promptBlock()}")

        // 记忆落在 store 上：新的一份 AgentMemory 读得回来
        memory.handleTool(args("""{"key":"校区","value":"兴庆"}"""))
        assertTrue(newMemory().promptBlock().contains("- 校区：兴庆"), newMemory().promptBlock())
    }
}
