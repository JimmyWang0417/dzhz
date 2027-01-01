@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.xjtu.toolbox.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.board.CardFace
import io.github.dzhz.ui.theme.DzhzTheme
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HomeFaceObservationTest {
    private class Host : HomeHost {
        override val audience = AccountType.UNDERGRADUATE
        override val honoredCards = setOf(HomeCard.CATEGORY_STATS)
        override val greetingName = ""
        override val dateLabel = ""
        override val weekNumber = 1
        override var stats by mutableStateOf(emptyMap<String, HomeStat>())
        override var openableRouteIds by mutableStateOf<Set<String>?>(null)
    }

    private class Section(val key: String) {
        var commits = 0
        var last: CardFace? = null

        @Composable
        fun Read(faces: Map<String, CardFace>) {
            val current = faces[key]
            SideEffect {
                last = current
                commits++
            }
        }
    }

    @Test fun updatesStayInTheSectionsThatReadTheChangedCards() {
        SwingUtilities.invokeAndWait {
            var host by mutableStateOf(Host())
            val library = Section(AppRoute.Library.id)
            val duplicate = Section(library.key)
            val attendance = Section(AppRoute.Attendance.id)
            var parent = 0
            var exam: HomeExam? = null
            val scene = ImageComposeScene(360, 800, Density(1f)) {
                DzhzTheme(dark = false, applySystemBars = false) {
                    val faces = rememberCardFaces(host, rememberHomeCatalog(host), host.honoredCards)
                    val nextExam = rememberHomeExam(host)
                    SideEffect {
                        parent++
                        exam = nextExam
                    }
                    library.Read(faces)
                    duplicate.Read(faces)
                    attendance.Read(faces)
                }
            }
            try {
                var time = 0L
                fun frame() { scene.render(time).close(); time += 8_333_333L }
                host.stats = mapOf(attendance.key to HomeStat("已签到"))
                repeat(3) { frame() }
                val counts = listOf(parent, attendance.commits, library.commits)
                host.stats = host.stats + (library.key to HomeStat("14:00"))
                frame()
                assertEquals("14:00", library.last?.stat)
                assertEquals(library.last, duplicate.last)
                assertEquals(counts[0], parent)
                assertEquals(counts[1], attendance.commits)
                assertEquals(counts[2] + 1, library.commits)

                host.stats = host.stats + (AppRoute.Iclassface.id to HomeStat("已刷卡", "08:30"))
                frame()
                assertTrue(attendance.last?.statDetail.orEmpty().contains("08:30"))
                host.stats = host.stats + (EXAM_KEY to HomeStat("考试", startAt = "2030-06-01T14:00"))
                frame()
                assertEquals("考试", exam?.title)
                host.openableRouteIds = setOf(attendance.key)
                frame()
                assertNull(library.last)
                assertNull(duplicate.last)
                host = Host()
                frame()
                assertNull(exam)
                assertEquals(library.key, library.last?.key)
                assertNull(library.last?.stat)
                assertNull(attendance.last?.stat)
            } finally {
                scene.close()
            }
        }
    }
}
