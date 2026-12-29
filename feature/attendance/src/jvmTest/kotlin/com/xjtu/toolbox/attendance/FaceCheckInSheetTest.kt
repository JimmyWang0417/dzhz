package com.xjtu.toolbox.attendance

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import java.io.File
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class FaceCheckInSheetTest {
    @Test
    fun loadsOnDemandAndOnlyOpensTheSchoolAfterConfirmation() = SwingUtilities.invokeAndWait {
        var reads = 0
        val opened = mutableListOf<String>()
        val source = object : AttendanceSource by AttendanceViewModelTest.FakeAttendanceSource() {
            override suspend fun getFaceCheckIn(): FaceCheckInInfo {
                reads++
                if (reads > 1) error("服务暂不可用")
                return FaceCheckInInfo(
                    listOf(
                        FaceCheckInCourse("示例课程", "示例教室", "1–2 节", "07:50–08:05", "08:05–08:15", FaceCheckInStatus.ENABLED),
                    ),
                    serviceAvailable = true,
                )
            }
        }
        val owner = object : LifecycleOwner, ViewModelStoreOwner, NavigationEventDispatcherOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val viewModelStore = ViewModelStore()
            override val navigationEventDispatcher = NavigationEventDispatcher()
        }
        val scene = ImageComposeScene(360, 740, Density(1f)) {
            CompositionLocalProvider(
                LocalLifecycleOwner provides owner,
                LocalViewModelStoreOwner provides owner,
                LocalNavigationEventDispatcherOwner provides owner,
            ) {
                XJTUToolBoxTheme(darkModeOverride = "light") {
                    AttendanceScreen(
                        source = source,
                        onBack = { error("意外返回") },
                        onOpenIclassface = { error("误入快速考勤流水") },
                        onOpenFaceCheckIn = faceCheckInLauncher(AccountType.UNDERGRADUATE) { url, onLaunched ->
                            opened += url
                            onLaunched()
                        },
                    )
                }
            }
        }
        var time = 0L
        fun settle() = repeat(90) { time += 16_000_000L; scene.render(time) }
        fun tree(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::tree)
        fun nodes() = scene.semanticsOwners.flatMap { tree(it.rootSemanticsNode) }.filter { it.boundsInRoot.height > 0f }
        fun SemanticsNode.labels() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        fun click(label: String) {
            val action = nodes().filter { node -> tree(node).any { label in it.labels() } }
                .mapNotNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }.lastOrNull()
            assertTrue(assertNotNull(action, label).invoke())
            settle()
        }
        try {
            settle()
            assertEquals(0, reads)
            click("人脸签到")
            assertEquals(1, reads)
            val labels = nodes().flatMap { it.labels() }
            assertTrue("示例课程" in labels)
            assertTrue(labels.any { "正常签到 07:50–08:05" in it && "迟到签到 08:05–08:15" in it })
            assertTrue(opened.isEmpty())
            val file = File("build/reports/layout/attendance-face.png")
            file.parentFile.mkdirs()
            file.writeBytes(assertNotNull(scene.render(time).encodeToData()).bytes)
            click("在浏览器打开学校考勤")
            assertEquals(listOf("https://bk-kq.xjtu.edu.cn/studenth5/student/home"), opened)
            click("人脸签到")
            val fallback = nodes().flatMap { it.labels() }
            assertTrue("示例课程" !in fallback)
            assertTrue("未取得今日课程，可在学校页面查看" in fallback)
            assertTrue("在浏览器打开学校考勤" in fallback)
            assertEquals(1, opened.size)
        } finally {
            scene.close()
            owner.viewModelStore.clear()
        }
    }
}
