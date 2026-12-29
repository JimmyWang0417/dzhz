package com.xjtu.toolbox.attendance

import com.xjtu.toolbox.platform.readBundledText
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Assume

class FaceNavigationTest {
    private val navigation = runBlocking { readBundledText("face-navigation.js") }
    private val generic = FaceCheckInTarget()
    private val course = FaceCheckInTarget(
        FaceCheckInCourse(
            "A'\\B", "东一", "08:00–09:45:00", "", "", FaceCheckInStatus.ENABLED,
            courseId = "7", teacher = "甲", courseCode = "S1",
        ),
    )

    @Test
    fun neverAutomatesFullPortalOrInterpolatesCourseText() {
        assertFailsWith<IllegalArgumentException> {
            faceNavigationScript(navigation, FaceCheckInTarget(web = true), FaceStep.OPEN)
        }
        for (step in FaceStep.entries) {
            val script = faceNavigationScript(navigation, course, step)
            assertFalse(script.contains(course.course!!.name))
            assertFalse(script.contains("getUserMedia"))
            assertFalse(script.contains("submit("))
        }
    }

    /** 在本地模拟学校页面，运行手机端实际使用的脚本。无网络、用户数据和相机。 */
    @Test
    fun routesOnlyToTheRequestedEnabledEntry() {
        val node = try {
            ProcessBuilder("node", "-").redirectErrorStream(true).start()
        } catch (e: IOException) {
            Assume.assumeNoException("需要 Node.js 执行离线页面用例", e)
            return
        }
        val script = buildString {
            for ((label, target) in listOf("generic" to generic, "course" to course)) {
                for (step in FaceStep.entries) {
                    appendLine("const $label$step = () => " + faceNavigationScript(navigation, target, step) + ";")
                }
            }
            appendLine(requireNotNull(FaceNavigationTest::class.java.getResourceAsStream("/attendance/face-navigation.cjs"))
                .bufferedReader().use { it.readText() })
        }
        try {
            node.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(script) }
            assertTrue(node.waitFor(15, TimeUnit.SECONDS), "页面测试超时")
            assertEquals(0, node.exitValue(), node.inputStream.bufferedReader().readText())
        } finally {
            node.destroyForcibly()
        }
    }
}
