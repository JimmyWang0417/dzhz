package com.xjtu.toolbox.agent.rive

import com.xjtu.toolbox.agent.rive.l10n.AgentRiveStrings
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AgentRiveL10nTest {
    @AfterTest
    fun tearDown() {
        AppLocale.overrideForTest(null)
    }

    @Test
    fun switchesBetweenZhAndEnWithPlaceholders() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        val zh = AgentRiveStrings.current
        assertEquals("素材加载失败", zh.assetLoadFailed)
        assertEquals("读取素材属性失败", zh.assetReadPropertiesFailed)
        assertEquals("素材缺少属性：[beat]", zh.rigMissingProperties(listOf("beat")))
        assertEquals("素材没有可用的状态机", zh.assetMissingStateMachine)
        assertEquals("Rive 初始化失败", zh.riveInitFailed)
        assertEquals("没有小岱在用", zh.riveWorkerIdleRelease)
        assertEquals("小岱的骨骼角色画不出来，改用静态图：boom", zh.rigRenderFallback("boom"))
        assertEquals("安装包里没有 raw/pidai_cat.riv", zh.assetMissingInPackage("raw/pidai_cat.riv"))
        assertEquals("位图没有像素", zh.bitmapMissingPixels)

        AppLocale.overrideForTest(ResolvedLanguage.EN)
        val en = AgentRiveStrings.current
        assertEquals("Failed to load Rive asset", en.assetLoadFailed)
        assertEquals("Failed to read Rive asset properties", en.assetReadPropertiesFailed)
        assertEquals("Rive asset is missing properties: [beat]", en.rigMissingProperties(listOf("beat")))
        assertEquals("Rive asset has no available state machine", en.assetMissingStateMachine)
        assertEquals("Failed to initialize Rive", en.riveInitFailed)
        assertTrue("Xiaodai" in en.riveWorkerIdleRelease)
        assertTrue("Xiaodai" in en.rigRenderFallback("boom") && "boom" in en.rigRenderFallback("boom"))
        assertEquals("Asset missing in package: raw/pidai_cat.riv", en.assetMissingInPackage("raw/pidai_cat.riv"))
        assertEquals("Bitmap has no pixels", en.bitmapMissingPixels)
    }

    @Test
    fun ofFollowsLanguageAndCountsTbd() {
        assertEquals("素材加载失败", AgentRiveStrings.of(ResolvedLanguage.ZH_CN).assetLoadFailed)
        assertEquals("Failed to load Rive asset", AgentRiveStrings.of(ResolvedLanguage.EN).assetLoadFailed)
        assertEquals(0, AgentRiveStrings.tbdCount(ResolvedLanguage.ZH_CN))
        assertEquals(2, AgentRiveStrings.tbdCount(ResolvedLanguage.EN))
    }
}
