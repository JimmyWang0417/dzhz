package com.xjtu.toolbox.plugin

import android.content.Context
import com.xjtu.toolbox.agent.AgentToolEnv
import com.xjtu.toolbox.agent.AndroidDocBackend
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.yellowpage.appYellowPageApi
import com.xjtu.toolbox.zyxf.AndroidZyxfSaver

/** The plugin tool registry receives no campus login or real-account cache in a demo session. */
internal class DemoPluginToolEnv(
    private val context: Context,
    private val demo: DemoScheduleHost,
) : AgentToolEnv {
    override val sessionManager = null
    override val activeUsername = demo.student.studentId
    override val accountType = AccountType.UNDERGRADUATE
    override val cache = demo.cache(demo.login.accountId)
    override val customCourses = demo.customCourses
    override val cardStore = null
    override val emptyRoomStore = null
    override fun yellowPage() = appYellowPageApi(context, accountId = demo.login.accountId)
    override fun nickname() = demo.student.name
    override fun cardInfo() = demo.student.cardInfo
    override suspend fun ywtbIdentity(site: SiteSession) = null
    override fun profileLines(collegeKnown: Boolean): List<String> = emptyList()
    override fun profileOrgs() = demo.student.department to demo.student.academy
    override val docBackend = AndroidDocBackend(context)
    override val zyxfSaver = AndroidZyxfSaver(context)
    override fun saveDownload(name: String, bytes: ByteArray) = null
}
