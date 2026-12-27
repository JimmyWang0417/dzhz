package com.xjtu.toolbox.ui.theme

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import io.github.dzhz.ui.LocalUiWords
import io.github.dzhz.ui.UiWords
import kotlin.test.Test
import kotlin.test.assertEquals

/** 验证 [XJTUToolBoxTheme] 随 [AppLocale.current] 切换 [LocalUiWords]，并在语言变更时即时响应。 */
class XJTUToolBoxThemeUiWordsTest {

    @Test
    fun localUiWordsTracksAppLocaleChanges() {
        var observed: UiWords? = null
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        val scene = ImageComposeScene(width = 200, height = 200, density = Density(1f)) {
            XJTUToolBoxTheme(applySystemBars = false) {
                observed = LocalUiWords.current
            }
        }
        try {
            scene.render().close()
            assertEquals(UiWords.Chinese, observed)

            AppLocale.overrideForTest(ResolvedLanguage.EN)
            scene.render().close()
            assertEquals(UiWords.English, observed)

            AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
            scene.render().close()
            assertEquals(UiWords.Chinese, observed)
        } finally {
            scene.close()
            AppLocale.overrideForTest(null)
        }
    }
}
