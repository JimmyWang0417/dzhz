package com.xjtu.toolbox.account

import com.xjtu.toolbox.account.l10n.AccountStrings
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.profile.proofGroups
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AccountL10nTest {
    @AfterTest
    fun tearDown() {
        AppLocale.overrideForTest(null)
    }

    @Test
    fun switchesBetweenZhAndEnWithPlaceholdersAndPlurals() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        val zh = AccountStrings.current
        assertEquals("账号管理", zh.title)
        assertEquals("已保存的账号（3）", zh.savedAccountsHeader(3))
        assertEquals("已保存 1 个账号", zh.menuAccountsSubtitleCount(1))
        assertEquals("已保存 3 个账号", zh.menuAccountsSubtitleCount(3))
        assertEquals("登录「统一身份认证」需要短信验证码", zh.mfaSummary("统一身份认证"))

        AppLocale.overrideForTest(ResolvedLanguage.EN)
        val en = AccountStrings.current
        assertEquals("Account Management", en.title)
        assertEquals("Saved Accounts (3)", en.savedAccountsHeader(3))
        assertEquals("1 saved account", en.menuAccountsSubtitleCount(1))
        assertEquals("3 saved accounts", en.menuAccountsSubtitleCount(3))
        assertEquals("Signing in to \"CAS\" requires an SMS verification code", en.mfaSummary("CAS"))
    }

    @Test
    fun proofGroupsFollowActiveLanguageWithoutFreezing() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        assertEquals("学校开具", proofGroups.first().title)
        assertEquals("成绩单", proofGroups.first().items.first().title)

        AppLocale.overrideForTest(ResolvedLanguage.EN)
        assertEquals("Issued by school", proofGroups.first().title)
        assertEquals("Transcript", proofGroups.first().items.first().title)
    }

    @Test
    fun friendlyErrorUiTextFollowsActiveLanguage() {
        val err = FriendlyError.uiText(RuntimeException("boom")) { AccountStrings.of(it).actionLogin }
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        assertTrue("登录失败" in err.resolve())
        AppLocale.overrideForTest(ResolvedLanguage.EN)
        assertTrue("Failed to sign in" in err.resolve())
    }

    @Test
    fun tbdEntriesAreTrackedPerLanguage() {
        assertEquals(0, AccountStrings.tbdCount(ResolvedLanguage.ZH_CN))
        assertTrue(AccountStrings.tbdCount(ResolvedLanguage.EN) > 0)
        assertTrue(AccountStrings.hasTbd(ResolvedLanguage.EN))
    }
}
