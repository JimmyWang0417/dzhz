package com.xjtu.toolbox.browser

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.xjtu.toolbox.testing.ComposeTestApplication
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/**
 * 「学校链接」页的离屏截图（#1056 文案精简与折叠改版），只给人工看效果用，默认跳过。
 * 设了 `SCHOOL_LINKS_SHOT_DIR` 才渲染并写出 PNG：
 * `SCHOOL_LINKS_SHOT_DIR=build/school-links-shots ./gradlew :app:testDebugUnitTest --tests '*SchoolLinksScreenshotTest*'`
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class SchoolLinksScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun shoot(name: String, dark: Boolean, summary: SchoolLinksSummary, expand: Boolean = false) {
        val dir = System.getenv("SCHOOL_LINKS_SHOT_DIR")
        assumeTrue("没设 SCHOOL_LINKS_SHOT_DIR，跳过", !dir.isNullOrBlank())
        compose.setContent {
            MiuixTheme(
                controller = remember {
                    ThemeController(colorSchemeMode = if (dark) ColorSchemeMode.Dark else ColorSchemeMode.Light)
                },
            ) {
                CompositionLocalProvider(LocalIsDarkTheme provides dark, LocalReducedEffects provides true) {
                    SchoolLinksScreen(
                        onBack = {},
                        onOpen = {},
                        stateReader = { summary },
                        settingsOpener = { true },
                    )
                }
            }
        }
        compose.waitForIdle()
        if (expand) {
            // 依次点开三个折叠项，看展开后的排版
            listOf("怎么开启", "不同手机的入口和叫法", SCHOOL_LINKS_TROUBLESHOOT_TITLE).forEach {
                compose.onNodeWithText(it).performScrollTo().performClick()
            }
            compose.waitForIdle()
        }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val out = File(dir!!).apply { mkdirs() }
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun inactiveLight() = shoot("inactive-light", false, SchoolLinksSummary(SchoolLinksStatus.INACTIVE, 0, 2))

    @Test fun inactiveDark() = shoot("inactive-dark", true, SchoolLinksSummary(SchoolLinksStatus.INACTIVE, 0, 2))

    @Test fun activeLight() = shoot("active-light", false, SchoolLinksSummary(SchoolLinksStatus.ACTIVE, 2, 2))

    @Test fun partialLight() = shoot("partial-light", false, SchoolLinksSummary(SchoolLinksStatus.PARTIAL, 1, 2))

    /** 三项全部展开：用一块更高的画布一次截完，检查折叠内容的排版与措辞。 */
    @Test
    @Config(qualifiers = "w360dp-h2200dp-xhdpi")
    fun expandedLight() = shoot("expanded-light", false, SchoolLinksSummary(SchoolLinksStatus.INACTIVE, 0, 2), expand = true)

    @Test
    @Config(qualifiers = "w360dp-h2200dp-xhdpi")
    fun expandedDark() = shoot("expanded-dark", true, SchoolLinksSummary(SchoolLinksStatus.ACTIVE, 2, 2), expand = true)
}
