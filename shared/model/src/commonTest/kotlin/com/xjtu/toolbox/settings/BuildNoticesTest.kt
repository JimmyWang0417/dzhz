package com.xjtu.toolbox.settings

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BuildNoticesTest {
    @Test
    fun prIdentifiesItselfBeforeConsentAndLogin() {
        val notices = BuildNotices(prNumber = 2345)
        val eula = assertNotNull(notices.eula)
        for (text in listOf("PR #2345", "非正式版", "未经审核", "丢失数据", "请勿转发", "官网", "下载正式版")) {
            assertContains(eula, text)
        }
        val login = assertNotNull(notices.login)
        assertContains(login, "PR #2345")
        assertContains(login, "信任该 PR 作者")
    }

    @Test
    fun devWarnsOnlyBeforeConsent() {
        val notices = BuildNotices(isDevApp = true)
        assertContains(assertNotNull(notices.eula), "可能不稳定")
        assertNull(notices.login)
    }

    @Test
    fun regularBuildsShowNoNotices() {
        val notices = BuildNotices()
        assertNull(notices.eula)
        assertNull(notices.login)
    }
}
