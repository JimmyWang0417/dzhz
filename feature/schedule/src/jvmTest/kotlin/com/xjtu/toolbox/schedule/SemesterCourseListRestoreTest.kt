package com.xjtu.toolbox.schedule

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class SemesterCourseListRestoreTest {
    /** #1478：有课时存下的状态，在空课表时恢复，再切回有课的学期。 */
    @Test
    fun restoringWithAnEmptySemesterDoesNotBreakTheNextOne() {
        val course = CourseItem(courseName = "示例课程", weekBits = "1111", dayOfWeek = 1, startSection = 1, endSection = 2, courseCode = "TEST01")
        var registry by mutableStateOf(SaveableStateRegistry(null) { true })
        var courses by mutableStateOf(listOf(course))
        var shown by mutableStateOf(true)
        var failure: Throwable? = null
        SwingUtilities.invokeAndWait {
            val scene = ImageComposeScene(400, 800, Density(1f)) {
                XJTUToolBoxTheme(darkModeOverride = "light") {
                    if (shown) CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                        SemesterCourseList(courses, emptyList(), onCourseClick = {})
                    }
                }
            }
            try {
                var frame = 0L
                fun settle() = repeat(3) { scene.render(frame++ * 16_000_000L) }
                fun showsCourse(): Boolean {
                    fun has(node: SemanticsNode): Boolean =
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { course.courseName in it.text } ||
                            node.children.any(::has)
                    return scene.semanticsOwners.any { has(it.rootSemanticsNode) }
                }

                settle()
                assertTrue(showsCourse(), "有课时应列出课程")
                val saved = registry.performSave()

                shown = false
                settle()
                registry = SaveableStateRegistry(saved) { true }
                courses = emptyList()
                shown = true
                settle()
                assertFalse(showsCourse(), "空课表不应列出课程")

                shown = false
                settle()
                courses = listOf(course)
                shown = true
                settle()
                assertTrue(showsCourse(), "切回有课的学期后应能重新列出课程")
            } catch (error: Throwable) { failure = error }
            finally { scene.close() }
        }
        failure?.let { throw it }
    }
}
