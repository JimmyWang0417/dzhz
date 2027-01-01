@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.xjtu.toolbox.home

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.theme.DzhzTheme
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals

class SearchLastResortTest {
    private class Directory(override val owner: AppRoute, override val title: String, val hit: (String) -> DirectoryHit?) : SearchDirectory {
        override suspend fun find(subject: String) = listOfNotNull(hit(subject))
    }

    private val inside = Directory(AppRoute.OfficialServices(), "官方服务") { DirectoryHit("进去搜", "", AppRoute.OfficialServices(it), lastResort = true) }
    private val places = Directory(AppRoute.CampusMap(), "地点") { if (it == "涵英楼") DirectoryHit("涵英楼", "楼", AppRoute.CampusMap(it)) else null }

    @Test fun lastResortShowsOnlyWhenNothingElseIsFound() = SwingUtilities.invokeAndWait {
        for ((query, shown) in listOf("挂科" to false, "涵英楼" to false, "心理咨询" to true)) {
            assertEquals(shown, "进去搜" in texts(query), query)
        }
    }

    private fun texts(query: String): List<String> {
        val scene = ImageComposeScene(360, 800, Density(1f)) {
            DzhzTheme(dark = false, applySystemBars = false) {
                ServiceSearchContent(query = query, onQueryChange = {}, onRoute = {}, directories = listOf(inside, places))
            }
        }
        try {
            repeat(4) { scene.render(it * 16_000_000L).close() }
            fun SemanticsNode.all(): List<String> = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + children.flatMap { it.all() }
            return scene.semanticsOwners.flatMap { it.rootSemanticsNode.all() }
        } finally {
            scene.close()
        }
    }
}
