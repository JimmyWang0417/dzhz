package com.xjtu.toolbox.schedule

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalComposeUiApi::class, ExperimentalUuidApi::class)
class TermPlanDetailsLayoutTest {
    @Test
    fun expandingDetailsScrollsTheToggleToTheTop() {
        val changes = (1..11).flatMap { course ->
            (0 until 16).map { week ->
                val start = 1_789_000_000_000L + (course + week * 7) * 86_400_000L
                CalendarSyncChange(
                    CalendarSyncKey(Uuid.random().toString(), "2026-2027-1", Uuid.random().toString(), CalendarSyncKey.TIMETABLE),
                    CalendarSyncFields("示例课程$course", "主楼D-20$course", "", start, start + 1),
                )
            }
        }
        val plan = CalendarSyncBatchPlan(CalendarSyncDestination("岱宗盒子课表", 7), changes, emptyList(), 0, 0)
        val scroll = ScrollState(0)
        var failure: Throwable? = null
        SwingUtilities.invokeAndWait {
            val scene = ImageComposeScene(720, 640, Density(2f)) {
                XJTUToolBoxTheme(darkModeOverride = "light") {
                    Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface).padding(20.dp)) {
                        Column(
                            Modifier.heightIn(max = 280.dp).verticalScroll(scroll),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            repeat(5) { Text("说明第 ${it + 1} 行") }
                            TermPlanDetails(plan, scroll)
                        }
                    }
                }
            }
            try {
                fun save(name: String, at: Long) {
                    val out = File("build/reports/layout/$name.png")
                    out.parentFile.mkdirs()
                    out.writeBytes(assertNotNull(scene.render(at).encodeToData()).bytes)
                }
                fun find(node: SemanticsNode, text: String): SemanticsNode? =
                    if (node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text in it.text }) node
                    else node.children.firstNotNullOfOrNull { find(it, text) }
                fun toggle(text: String) = assertNotNull(find(scene.semanticsOwners.first().rootSemanticsNode, text))

                save("term-plan-details-closed", 0)
                assertEquals(0, scroll.value)
                assertNotNull(toggle("查看明细（11 门课）").config.getOrNull(SemanticsActions.OnClick)?.action).invoke()
                for (frame in 1..90) scene.render(frame * 16_000_000L)
                save("term-plan-details-open", 91 * 16_000_000L)
                assertTrue(scroll.value > 0, "展开后应滚动")
                assertTrue(toggle("收起明细").boundsInRoot.top - 40f < 4f, "这一行应到滚动区顶部")
            } catch (error: Throwable) { failure = error }
            finally { scene.close() }
        }
        failure?.let { throw it }
    }
}
