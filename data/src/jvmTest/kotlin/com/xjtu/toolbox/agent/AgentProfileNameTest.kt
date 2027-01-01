package com.xjtu.toolbox.agent

import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.profile.CallNames
import com.xjtu.toolbox.profile.UsualCampus
import com.xjtu.toolbox.yellowpage.YellowPageSource
import com.xjtu.toolbox.zyxf.ZyxfSaver
import java.io.OutputStream
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** 用户画像每段对话都发给模型服务商：不带真实姓名和学号。 */
class AgentProfileNameTest {
    init { FakeCampusProxy.installFakeUpstreams() }

    private val demo = DemoScheduleHost()

    private fun tools(asDemo: DemoScheduleHost? = null) = AgentToolRegistry(
        env = object : AgentToolEnv {
            override val sessionManager = null
            override val activeUsername = demo.student.studentId
            override val accountType = AccountType.UNDERGRADUATE
            override val cache = demo.cache(demo.login.accountId)
            override val customCourses = demo.customCourses
            override val cardStore = null
            override val emptyRoomStore = null
            override fun yellowPage(): YellowPageSource = error("unused")
            override fun nickname() = "张建国"
            override fun cardInfo() = demo.student.cardInfo
            override suspend fun ywtbIdentity(site: SiteSession): Pair<String, String>? = null
            override fun profileOrgs() = null to null
            override val docBackend: AgentDocBackend get() = error("unused")
            override val zyxfSaver = object : ZyxfSaver {
                override fun save(fileName: String, mimeType: String, write: (OutputStream) -> Long): String? = null
            }
            override fun saveDownload(name: String, bytes: ByteArray): String? = null
        },
        host = AgentHost.None,
        demo = asDemo,
    )

    @Test
    fun theRealNameStaysOnTheDevice() = runTest {
        val context = tools().userContext(allowNetwork = false)
        assertTrue("- 常用校区：" in context, context)
        assertFalse("张建国" in context, context)
        assertFalse(demo.student.studentId in context, context)
    }

    /** 演示账号的设置存在它自己的编号下，不是演示学号。 */
    @Test
    fun theDemoUsesTheNameAndCampusChosenInSettings() = runTest {
        try {
            CallNames.setCustom(DEMO_ACCOUNT_ID, "小明")
            UsualCampus.choose(DEMO_ACCOUNT_ID, "创新港校区")
            assertTrue("小明" in tools(demo).userContext(allowNetwork = false))
            val rooms = tools(demo).execute("get_empty_rooms", "{}")
            assertTrue("创新港" in rooms, rooms)
        } finally {
            UsualCampus.choose(DEMO_ACCOUNT_ID, null)
            CallNames.set(DEMO_ACCOUNT_ID, CallNames.DEFAULT)
        }
    }
}
