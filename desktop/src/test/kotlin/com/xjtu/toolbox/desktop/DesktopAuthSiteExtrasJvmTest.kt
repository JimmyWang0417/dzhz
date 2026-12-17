package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.desktop.jiaocai.DesktopJiaocaiTermTextbooks
import com.xjtu.toolbox.desktop.jiaocai1.DesktopJiaocai1ShelfStore
import com.xjtu.toolbox.desktop.jiaocai1.desktopCacheRoot
import com.xjtu.toolbox.desktop.lms.DesktopLmsSaver
import com.xjtu.toolbox.jiaocai1.AppJiaocai1Source
import com.xjtu.toolbox.jiaocai1.Jiaocai1FakeUpstream
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfRecord
import com.xjtu.toolbox.jiaocai1.Jiaocai1ViewModel
import com.xjtu.toolbox.lms.LmsDownloadResult
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.TextbookItem
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** 站点登录装配之外、各站点在桌面端自带的那几块（教材书架 / 本学期教材 / 学堂落盘 / 教材 ViewModel），见 [DesktopAuthSiteLoginJvmTest]。 */
class DesktopAuthSiteExtrasJvmTest {

    @Test
    fun `本学期我的教材：读课表缓存里本学期的教材，只留有实质教材的`() = withDesktopFakeCampus("jiaocai") {
        AccountContext.activeAccountId = "2210000001"
        val cache = desktopAccountCache("2210000001")
        ScheduleCache.writeCurrentTerm(cache, "2025-2026-1")
        ScheduleCache.writeTextbooks(
            cache, "2025-2026-1",
            listOf(
                TextbookItem(courseName = "高等数学", textbookName = "高等数学（上）"),
                TextbookItem(courseName = "体育"),
            ),
        )
        val books = runBlocking { DesktopJiaocaiTermTextbooks(newDesktopAuth()).currentTerm() }
        assertEquals(listOf("高等数学"), books.map { it.courseName })
        assertEquals("高等数学（上）", books.single().textbookName)
    }

    @Test
    fun `书架：桌面这份落盘实现能往返（新增、改进度、排序、删除）`() {
        val store = DesktopJiaocai1ShelfStore(keyValueStore("jiaocai1_shelf_unit_test"))
        runBlocking {
            store.upsert(
                Jiaocai1ShelfRecord(
                    ssno = "A", title = "示例教材甲", author = "示例甲", coverUrl = "",
                    totalPages = 10, lastReadIndex = 0, lastReadAt = 100L, addedAt = 100L,
                ),
            )
            store.upsert(
                Jiaocai1ShelfRecord(
                    ssno = "B", title = "示例教材乙", author = "示例乙", coverUrl = "",
                    totalPages = 20, lastReadIndex = 3, lastReadAt = 200L, addedAt = 200L,
                ),
            )
            assertEquals(listOf("B", "A"), store.observeAll().first().map { it.ssno })

            store.updateProgress("A", index = 4, at = 300L, totalPages = 10)
            val a = assertNotNull(store.get("A"))
            assertEquals(4, a.lastReadIndex)
            assertEquals(300L, a.lastReadAt)
            assertEquals(listOf("A", "B"), store.observeAll().first().map { it.ssno })

            store.delete("B")
            assertEquals(listOf("A"), store.observeAll().first().map { it.ssno })
        }
    }

    @Test
    fun `ViewModel：分类树取回来后缓存端口为 null 也不影响（桌面没有 DataCache）`() = withDesktopFakeCampus("jiaocai1") {
        val auth = newDesktopAuth()
        assertTrue(loginDesktop(auth), "真登录应当成功")
        runBlocking { auth.ensureSession(DesktopAuth.JIAOCAI_SITE_KEY) }
        val site = assertNotNull(auth.sessionManager.getSiteOrNull(DesktopAuth.JIAOCAI_SITE_KEY))

        val source = AppJiaocai1Source(site, desktopCacheRoot())
        val shelf = DesktopJiaocai1ShelfStore(keyValueStore("jiaocai1_shelf_vm_test"))
        // cache = null：与 ToolboxDesktopApp 里那条路由的装配一致
        val vm = Jiaocai1ViewModel(source, shelf, cache = null)
        vm.bind()
        vm.loadCategories()
        // 单测里没有主线程循环 ⇒ 直接等状态。
        val deadline = System.currentTimeMillis() + 10_000
        while (vm.categoryRoots.isEmpty() && vm.categoryError == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
        assertEquals(
            Jiaocai1FakeUpstream.ROOT_CATEGORY_NAME,
            vm.categoryRoots.single().name,
            "分类树应当从夹具取回来了：error=${vm.categoryError}",
        )
        source.closePages()
    }

    @Test
    fun `桌面落盘：写进用户下载目录并按活动分文件夹，失败不留半成品`() {
        // 落盘不依赖会话：把 user.home 指到临时目录，写一份再读回来
        val oldHome = System.getProperty("user.home")
        val root = Files.createTempDirectory("xjtu-desktop-lms-save").toFile()
        System.setProperty("user.home", root.absolutePath)
        try {
            val ok = runBlocking {
                DesktopLmsSaver.save(
                    name = "作业附件.pdf",
                    mimeType = "",
                    folder = "数据结构（示例课）/第十三次作业",
                ) { out ->
                    out.write("PDF".toByteArray())
                    LmsDownloadResult.Ok
                }
            }
            assertEquals(LmsDownloadResult.Ok, ok)
            val saved = File(root, "Downloads/数据结构（示例课）/第十三次作业/作业附件.pdf")
            assertTrue(saved.exists(), "应当落在 $saved")
            assertEquals("PDF", saved.readText())

            // 已结束活动（403 → Forbidden）：不留半成品文件（与 Android 的 resolver.delete 同句语义）
            val closed = runBlocking {
                DesktopLmsSaver.save("半成品.pdf", "", "数据结构（示例课）") { LmsDownloadResult.Forbidden }
            }
            assertEquals(LmsDownloadResult.Forbidden, closed)
            assertFalse(File(root, "Downloads/数据结构（示例课）/半成品.pdf").exists())
        } finally {
            System.setProperty("user.home", oldHome)
        }
    }
}
