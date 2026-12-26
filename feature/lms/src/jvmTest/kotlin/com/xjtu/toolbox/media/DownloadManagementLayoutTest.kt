package com.xjtu.toolbox.media

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import java.io.File
import javax.swing.SwingUtilities
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class DownloadManagementLayoutTest {
    @Test
    fun focusesDownloadedFileAfterTheFileListLoads() {
        SwingUtilities.invokeAndWait {
            val records = List(24) { index ->
                DownloadedFile(
                    name = "学辅讲义 ${index + 1}",
                    mimeType = "application/pdf",
                    uri = "fixture:$index",
                    savedAt = 0,
                    category = DownloadedFile.CATEGORY_ZYXF,
                )
            }
            val target = records[18]
            val scan = CompletableDeferred<Unit>()
            val tasks = FixtureTasks(null)
            val events = MutableSharedFlow<Unit>(replay = 1).apply { tryEmit(Unit) }
            val files = FixtureFiles(records, scan, events)
            val scene = ImageComposeScene(390, 820, Density(1f)) {
                XJTUToolBoxTheme(darkModeOverride = "light") {
                    DownloadManagerScreen(
                        host = tasks,
                        onBack = {},
                        dirInfo = DownloadDirInfo("fixture", emptyList()),
                        files = files,
                        focusFileUri = target.uri,
                    )
                }
            }
            try {
                var time = 0L
                fun render() {
                    repeat(30) {
                        time += 16_000_000L
                        scene.render(time)
                    }
                }
                fun displayed(name: String) = scene.semanticsOwners
                    .flatMap { descendants(it.rootSemanticsNode) }
                    .any { name in it.labels() && it.boundsInRoot.height > 0f }

                render()
                assertFalse(displayed(target.name))
                scan.complete(Unit)
                render()
                assertTrue(displayed(target.name))
                assertFalse(displayed(records.first().name))
                val reads = files.reads
                tasks.reportFailure()
                render()
                assertEquals(1, tasks.failedSnapshots)
                assertEquals(reads, files.reads)
                events.tryEmit(Unit)
                render()
                assertEquals(reads + 1, files.reads)
                assertTrue(displayed(target.name))
                val screenshot = File("build/reports/layout/download-file-location.png")
                screenshot.parentFile.mkdirs()
                screenshot.writeBytes(assertNotNull(scene.render(time).encodeToData()).bytes)
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun collapsedGroupCanBeSelectedAndSwipeRequiresConfirmation() {
        SwingUtilities.invokeAndWait {
            val first = DownloadedFile("讲义 A", "application/pdf", "fixture:a", 0)
            val second = first.copy(name = "讲义 B", uri = "fixture:b")
            val transcript = first.copy(name = "学期成绩", uri = "fixture:c", category = DownloadedFile.CATEGORY_TRANSCRIPT)
            val scan = CompletableDeferred<Unit>()
            val files = FixtureFiles(listOf(first, second, transcript), scan)
            val replay = DownloadTask(
                id = 1, activityId = 1, courseName = "示例课程", activityTitle = "示例回放",
                cameraType = "instructor", videoUrl = "", audioSource = "", filePath = "",
                fileSize = 1024, downloadedSize = 1024, status = DownloadStatus.COMPLETED, createTime = 0,
            )
            val tasks = FixtureTasks(replay)
            val currentHost = mutableStateOf<DownloadsHost>(tasks)
            val scene = ImageComposeScene(390, 820, Density(1f)) {
                XJTUToolBoxTheme(darkModeOverride = "light") {
                    DownloadManagerScreen(
                        host = currentHost.value,
                        onBack = {},
                        dirInfo = DownloadDirInfo("fixture", emptyList()),
                        files = files,
                    )
                }
            }
            try {
                var time = 0L
                fun render() {
                    repeat(25) {
                        time += 16_000_000L
                        scene.render(time)
                    }
                }
                fun nodes() = scene.semanticsOwners.flatMap { descendants(it.rootSemanticsNode) }
                fun find(label: String) = nodes().firstOrNull { label in it.labels() }
                fun click(label: String) {
                    val action = nodes().firstNotNullOfOrNull { node ->
                        node.config.getOrNull(SemanticsActions.OnClick)?.action?.takeIf { label in node.labels() }
                    }
                    assertTrue(assertNotNull(action, "找不到可点击的「$label」").invoke())
                    render()
                }
                fun swipe(label: String) {
                    val y = assertNotNull(find(label)).boundsInRoot.center.y
                    val start = time / 1_000_000L
                    scene.sendPointerEvent(PointerEventType.Press, Offset(343f, y), timeMillis = start, type = PointerType.Touch)
                    for (step in 1..8) {
                        scene.sendPointerEvent(PointerEventType.Move, Offset(343f - 33f * step, y),
                            timeMillis = start + step * 24, type = PointerType.Touch)
                    }
                    scene.sendPointerEvent(PointerEventType.Release, Offset(79f, y),
                        timeMillis = start + 210, type = PointerType.Touch)
                    time += 210_000_000L
                    render()
                }

                render()
                assertNotNull(find(replay.activityTitle))
                assertFalse(first.name in nodes().flatMap { it.labels() })
                scan.complete(Unit)
                render()
                assertNotNull(find(first.name))
                click("思源文件")
                assertFalse(first.name in nodes().flatMap { it.labels() })
                click("批量管理")
                click("全选课堂回放")
                tasks.reportFailure()
                render()
                assertTrue(tasks.failedSnapshots > 0)
                assertNotNull(find(replay.activityTitle))
                assertNotNull(find("已选 1 项"))
                click("取消全选课堂回放")
                click("全选电子成绩单")
                assertNotNull(find("已选 1 项"))
                click("全选思源文件")
                assertNotNull(find("已选 3 项"))
                click("思源文件")
                assertNotNull(find(first.name))
                assertNotNull(find("已选 3 项"))
                val screenshot = File("build/reports/layout/download-group-selection.png")
                screenshot.parentFile.mkdirs()
                screenshot.writeBytes(assertNotNull(scene.render(time).encodeToData()).bytes)
                click("取消全选思源文件")
                assertNotNull(find("已选 1 项"))
                assertNotNull(find("取消全选电子成绩单"))
                assertNotNull(find("全选思源文件"))
                click("取消清理")

                swipe(first.name)
                assertEquals(emptyList(), files.deleted)
                click("取消")
                assertNotNull(find(first.name))
                swipe(first.name)
                click("删除")
                assertEquals(listOf(first.uri), files.deleted)
                assertFalse(first.name in nodes().flatMap { it.labels() })
                assertNotNull(find(second.name))
                assertNotNull(find(transcript.name))

                val nextReplay = replay.copy(activityTitle = "切换后的回放")
                val nextHost = FixtureTasks(nextReplay)
                currentHost.value = nextHost
                render()
                assertNotNull(find(nextReplay.activityTitle))
                assertNotNull(find(second.name))
                assertNotNull(find(transcript.name))

                swipe(nextReplay.activityTitle)
                assertTrue(nextHost.deletedTasks.isEmpty())
                click("删除")
                assertEquals(listOf(nextReplay.id to true), nextHost.deletedTasks)
                assertFalse(nextReplay.activityTitle in nodes().flatMap { it.labels() })
                assertNotNull(find(second.name))
            } finally {
                scene.close()
            }
        }
    }

    private fun descendants(node: SemanticsNode): List<SemanticsNode> =
        listOf(node) + node.children.flatMap(::descendants)

    private fun SemanticsNode.labels() =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

    private class FixtureFiles(
        private var records: List<DownloadedFile>,
        private val ready: CompletableDeferred<Unit>,
        private val events: MutableSharedFlow<Unit>? = null,
    ) : DownloadedFilesHost {
        override fun fileChanges(taskChanges: kotlinx.coroutines.flow.Flow<Unit>) = events
        var reads = 0
        val deleted = mutableListOf<String>()
        override suspend fun list(): List<DownloadedFile> {
            reads++
            ready.await()
            return records
        }
        override fun open(record: DownloadedFile) = Unit
        override suspend fun delete(record: DownloadedFile) {
            deleted += record.uri
            records = records.filterNot { it.uri == record.uri }
        }
    }

    private class FixtureTasks(private val task: DownloadTask?) : DownloadsHost {
        override val videoDirPath = "fixture"
        override val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        private var failed = false
        val deletedTasks = mutableListOf<Pair<Long, Boolean>>()
        var failedSnapshots = 0
            private set

        fun reportFailure() {
            failed = true
            check(changes.tryEmit(Unit))
        }

        override suspend fun snapshot(): DownloadsSnapshot {
            if (failed) {
                failedSnapshots++
                return DownloadsSnapshot(emptyList(), DownloadStats(0, 0, 0), isFresh = false)
            }
            val available = listOfNotNull(task?.takeUnless { candidate -> deletedTasks.any { it.first == candidate.id } })
            return DownloadsSnapshot(available, DownloadStats(0, available.size, 0))
        }

        override suspend fun pauseDownload(taskId: Long) = Unit
        override suspend fun resumeDownload(taskId: Long) = Unit
        override suspend fun cancelDownload(taskId: Long) = Unit
        override suspend fun deleteTask(taskId: Long, deleteFile: Boolean) {
            deletedTasks += taskId to deleteFile
        }
        override suspend fun pauseAll() = Unit
        override suspend fun resumeAll() = Unit
        override suspend fun cancelAll() = Unit
    }
}
