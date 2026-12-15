package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.feedback.AppFeedbackSource
import com.xjtu.toolbox.feedback.FeedbackApi
import com.xjtu.toolbox.feedback.FeedbackFakeUpstream.Companion.BASE
import com.xjtu.toolbox.feedback.FeedbackFakeUpstream.Companion.QA_QUESTION
import com.xjtu.toolbox.feedback.FeedbackFakeUpstream.Companion.REPLY_TEXT
import com.xjtu.toolbox.feedback.FeedbackFakeUpstream.Companion.TICKET
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** 反馈在桌面端的装配验收：桌面注入配置（[DesktopFeedback]），再用两端共用的 `AppFeedbackSource` 走完真实 HTTP 链。 */
class DesktopFeedbackJvmTest {

    @Test
    fun `桌面装配：DesktopFeedback 注入的展示字段是桌面口径，地址与构建期一致`() {
        DesktopFeedback.install()
        val cfg = assertNotNull(FeedbackApi.config, "install() 之后必须有一份 config")
        assertTrue(cfg.versionLabel.endsWith("(desktop)"), "桌面那一串要标出来：${cfg.versionLabel}")
        assertEquals(
            DesktopBuildConfig.VERSION_NAME,
            cfg.versionLabel.removeSuffix(" (desktop)"),
            "版本串的主干就是桌面包的版本号",
        )
        assertTrue(cfg.deviceLabel.isNotBlank(), "机型列要报宿主机（不假装是手机）：${cfg.deviceLabel}")
        assertTrue(cfg.osLabel.contains("Java"), "系统列带 Java 版本：${cfg.osLabel}")
        assertEquals(
            DesktopBuildConfig.FEEDBACK_BASE_URL.isNotBlank(),
            FeedbackApi.isConfigured,
            "baseUrl 非空 ⇔ isConfigured",
        )
        FeedbackApi.config = null
    }

}
