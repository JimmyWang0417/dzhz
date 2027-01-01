package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.profile.CallNameMode
import com.xjtu.toolbox.profile.CallNames
import com.xjtu.toolbox.profile.UsualCampus
import com.xjtu.toolbox.settings.SettingsStore
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 「叫我小张」「我搬到创新港了」：小岱直接改设置。 */
class AgentPersonalSettingsTest {
    private val account = "agent_personal_${Random.nextLong()}"
    private val settings = AgentAppSettings(
        SettingsStore(AgentMemoryTest.FakeStore()), AccountType.UNDERGRADUATE, dispatcher = Dispatchers.Unconfined, account = { account },
    )

    private fun set(key: String, value: String) = runBlocking {
        settings.query(buildJsonObject { put("key", key); put("value", value) })
    }

    @Test
    fun theUserCanPickAnyName() {
        assertContains(set("call_name", "小张"), "小张")
        assertEquals("小张", CallNames.of(account, "张建国"))
        set("call_name", "全名")
        assertEquals("张建国", CallNames.of(account, "张建国"))
        set("call_name", "这是一个长得放不进问候语里的称呼")
        assertEquals(CallNameMode.FULL, CallNames.mode(account), "太长的不收，也不截断")
    }

    @Test
    fun campusNamesAreRecognisedOrRefused() {
        set("usual_campus", "创新港")
        assertEquals("创新港校区", UsualCampus.chosen(account))
        set("usual_campus", "陵水")
        assertEquals("创新港校区", UsualCampus.chosen(account))
        set("usual_campus", "自动")
        assertNull(UsualCampus.chosen(account))
    }
}
