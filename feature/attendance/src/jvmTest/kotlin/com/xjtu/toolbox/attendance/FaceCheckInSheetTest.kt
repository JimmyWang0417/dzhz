package com.xjtu.toolbox.attendance

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import io.github.dzhz.ui.controls.PillButton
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
    fun loadsOnDemandAndEntersVerificationOnlyAfterConfirmation() = SwingUtilities.invokeAndWait {
        var reads = 0
        val viewing = mutableStateOf(false)
        val opened = mutableListOf<FaceCheckInTarget>()
        val locations = mutableListOf<String?>()
        val source = object : AttendanceSource by AttendanceViewModelTest.FakeAttendanceSource() {
            override suspend fun getFaceCheckIn(): FaceCheckInInfo {
                reads++
                if (reads == 2) error("服务暂不可用")
                return FaceCheckInInfo(
                    listOf(
                        FaceCheckInCourse("示例课程", "示例教室", "08:00–09:45", "07:50–08:05", "08:05–08:15", FaceCheckInStatus.ENABLED, courseId = "7"),
                    ),
                    serviceAvailable = true, courseServiceAvailable = true,
                )
            }

            override suspend fun getFaceCheckInLocation(courseId: String?): FaceCheckInLocation {
                locations += courseId
                if (courseId != null && reads >= 3) return FaceCheckInLocation("其他教室", "教室不匹配", true)
                return FaceCheckInLocation("示例教室", "", false)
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
                    if (viewing.value) {
                        FaceCheckInContent(source, { viewing.value = false }) { target, close ->
                            androidx.compose.runtime.LaunchedEffect(target) { opened += target }
                            PillButton("结束测试", close)
                        }
                    } else AttendanceScreen(
                        source = source,
                        onBack = { error("意外返回") },
                        onOpenIclassface = { error("误入快速考勤流水") },
                        onOpenFaceCheckIn = faceCheckInLauncher(AccountType.UNDERGRADUATE) { viewing.value = true },
                    )
                }
            }
        }
        var time = 0L
        fun settle() = repeat(90) { time += 16_000_000L; scene.render(time) }
        fun tree(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::tree)
        fun nodes() = scene.semanticsOwners.flatMap { tree(it.rootSemanticsNode) }.filter { it.boundsInRoot.height > 0f }
        fun SemanticsNode.labels() =
            config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        fun click(label: String) {
            val action = nodes().filter { node -> tree(node).any { label in it.labels() } }
                .mapNotNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }.lastOrNull()
            assertTrue(assertNotNull(action, label).invoke())
            settle()
        }
        try {
            settle()
            assertEquals(0, reads)
            assertTrue(nodes().none { it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { t -> t.text == "人脸签到" } })
            assertTrue(nodes().any { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().contains("人脸签到") })
            assertTrue(nodes().any { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { d -> "快速考勤流水" in d } })
            click("人脸签到")
            assertEquals(1, reads)
            val labels = nodes().flatMap { it.labels() }
            assertTrue("示例课程" in labels)
            assertTrue(labels.any { "正常签到 07:50–08:05" in it && "迟到签到 08:05–08:15" in it })
            assertTrue(opened.isEmpty())
            val file = File("build/reports/layout/attendance-face.png")
            file.parentFile.mkdirs()
            file.writeBytes(assertNotNull(scene.render(time).encodeToData()).bytes)
            assertTrue("打开相机" in labels && "打开网页版" in labels && "相机尚未开启" in labels)
            assertEquals(null, locations.first())
            click("示例课程")
            assertEquals("7", locations.last())
            assertTrue(opened.isEmpty())
            click("打开相机")
            assertEquals("7", opened.single().course?.courseId)
            assertTrue(!opened.single().web)
            click("结束测试")
            assertTrue("今日课程未能加载，可刷新重试。" in nodes().flatMap { it.labels() })
            assertEquals(1, opened.size)
            click("刷新")
            assertEquals(3, reads)
            assertTrue("教室不匹配" in nodes().flatMap { it.labels() })
            assertTrue(nodes().any { node ->
                node.config.contains(SemanticsProperties.Disabled) && tree(node).any { "打开相机" in it.labels() }
            })
            assertEquals(1, opened.size)
            click("通用签到")
            click("打开相机")
            assertEquals(FaceCheckInTarget(), opened.last())
            click("结束测试")
            click("打开网页版")
            assertEquals(FaceCheckInTarget(web = true), opened.last())
            assertEquals(3, opened.size)
        } finally {
            scene.close()
            owner.viewModelStore.clear()
        }
    }
}
