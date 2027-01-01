@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.xjtu.toolbox.home

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.PrivateThings
import io.github.dzhz.ui.effect.PrivacyVeilPrefs
import io.github.dzhz.ui.theme.DzhzTheme
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals

class SearchAnswerPrivacyTest {
    private object Home : HomeHost {
        override val audience = AccountType.UNDERGRADUATE
        override val honoredCards = emptySet<HomeCard>()
        override val greetingName = ""
        override val dateLabel = ""
        override val weekNumber = 0
        override val stats = mapOf(AppRoute.CampusCard.id to HomeStat("¥32.10"))
    }

    @Test fun balanceAnswerFollowsTheHideAmountsSetting() = SwingUtilities.invokeAndWait {
        val before = PrivacyVeilPrefs.hides(PrivateThings.Amounts)
        try {
            for (hides in listOf(false, true)) {
                PrivacyVeilPrefs.setHides(PrivateThings.Amounts, hides)
                val texts = texts("没钱了")
                assertEquals(1, texts.count { it == "校园卡余额" })
                assertEquals(!hides, "¥32.10" in texts)
            }
        } finally {
            PrivacyVeilPrefs.setHides(PrivateThings.Amounts, before)
        }
    }

    private fun texts(query: String): List<String> {
        val scene = ImageComposeScene(360, 800, Density(1f)) {
            DzhzTheme(dark = false, applySystemBars = false) {
                ServiceSearchContent(query = query, onQueryChange = {}, onRoute = {}, home = Home)
            }
        }
        try {
            repeat(3) { scene.render(it * 16_000_000L).close() }
            fun SemanticsNode.all(): List<String> = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + children.flatMap { it.all() }
            return scene.semanticsOwners.flatMap { it.rootSemanticsNode.all() }
        } finally {
            scene.close()
        }
    }
}
