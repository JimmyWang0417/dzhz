package com.xjtu.toolbox.library

import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * 图书馆竖屏整页出图自查（布局改动后看效果）。平时跳过；要出图时同 [PlanRenderPreviewJvmTest] 设 `LIB_SEATS_DUMP`，
 * 图写到 build/plan-preview/page-*.png。数据源用座位快照拼的假上游，不连网。
 */
@OptIn(ExperimentalComposeUiApi::class)
class LibraryPagePreviewJvmTest {
    @Test
    fun renderPortraitPage() {
        val dumpPath = System.getenv("LIB_SEATS_DUMP")
        org.junit.Assume.assumeTrue("出图工具：设 LIB_SEATS_DUMP 指向座位快照才跑", dumpPath != null)
        dumpPath!!
        val dump = Json.parseToJsonElement(File(dumpPath).readText()) as JsonObject
        val out = File("build/plan-preview").apply { mkdirs() }
        val source = SnapshotSource(dump)
        for (dark in listOf(false, true)) {
            shot(File(out, "page-${if (dark) "dark" else "light"}.png"), dark) {
                LibraryScreen(source = source, onBack = {}, demo = true)
            }
        }
        // 平板横放：卡放到右侧一栏
        shot(File(out, "page-tablet.png"), false, width = 2560, height = 1600) {
            LibraryScreen(source = source, onBack = {}, demo = true)
        }
        // 选中一个空座（底部卡由页面给，这里只看地图本身）
        val area = "north4southwest"
        val layout = SeatLayout(source.seatsOf(area))
        val seat = layout.seats.first { it.available }
        val map = runBlocking { loadPlanMap(area) }!!
        val images = decodePlanImages(blankPng(map.w, map.h), emptyMap())!!
        // 放大后：左上角出缩略图
        shot(File(out, "page-zoomed.png"), false) {
            val ui = remember { SeatPlanUiState() }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                androidx.compose.runtime.snapshotFlow { ui.transform.ready }.first { it }
                ui.transform.zoomAround(ui.transform.homeScale * 3f, Offset(300f, 700f))
            }
            SeatPlanPanel(
                layout = layout, images = images, selectedArea = area, loading = false, error = null,
                onRetry = {}, onShowList = {}, favorites = emptySet(), onToggleFavorite = {},
                onRefresh = {}, state = ui,
                modifier = Modifier.fillMaxSize(),
            )
        }
        shot(File(out, "page-seat.png"), false) {
            val ui = remember { SeatPlanUiState().apply { selected.value = seat.seatId } }
            SeatPlanPanel(
                layout = layout, images = images, selectedArea = area, loading = false, error = null,
                onRetry = {}, onShowList = {}, favorites = emptySet(), onToggleFavorite = {},
                onRefresh = {}, state = ui,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    fun renderFavoriteSeatsPage() {
        org.junit.Assume.assumeTrue(System.getenv("LIB_FAVORITES_PREVIEW") == "1")
        val prefs = com.xjtu.toolbox.platform.keyValueStore("library_favorites_demo")
        val third = "xingqing3floor-东区|A02"
        val fourth = "xingqing4floor-西区|B09"
        val source = com.xjtu.toolbox.demo.DemoLibrarySource(kotlin.time.Clock.System)
        val out = File("build/plan-preview").apply { mkdirs() }
        try {
            prefs.putStringSet("favorite_seats", setOf(third, fourth, "056"))
            LibraryFavorites.update(true) {
                it.arrangement.copy(
                    categories = listOf("带插座", "靠窗"),
                    categoryBySeat = mapOf(third to "带插座", fourth to "带插座"),
                    shortcuts = listOf(third, fourth),
                )
            }
            shot(
                File(out, "favorites-entry.png"), false,
                followUpShots = listOf(
                    Offset(652f, 52f) to File(out, "favorites-page.png"),
                    Offset(700f, 150f) to File(out, "favorites-shortcut-editor.png"),
                ),
            ) { LibraryScreen(source = source, onBack = {}, demo = true) }
            shot(
                File(out, "favorites-entry.png"), false,
                followUpShots = listOf(
                    Offset(652f, 52f) to File(out, "favorites-page.png"),
                    Offset(235f, 232f) to File(out, "favorites-located.png"),
                ),
                verify = { scene ->
                    val words = scene.semanticsOwners.flatMap { it.rootSemanticsNode.visibleTexts() }
                    assertTrue(words.any { it.contains("三楼") && it.contains("东区") }, "定位后显示三楼东区，实际文本：$words")
                    assertTrue("预约 A02" in words, "定位后出现 A02 的预约按钮，实际文本：$words")
                },
            ) { LibraryScreen(source = source, onBack = {}, demo = true) }
            assertNull(source.bookingInfo(), "点收藏快捷位只能定位座位")
            shot(
                File(out, "favorites-entry-dark.png"), true,
                followUpShots = listOf(Offset(652f, 52f) to File(out, "favorites-page-dark.png")),
            ) { LibraryScreen(source = source, onBack = {}, demo = true) }
        } finally {
            prefs.clear()
        }
    }

    @Test
    fun renderRecommendationSelection() {
        org.junit.Assume.assumeTrue(System.getenv("LIB_FAVORITES_PREVIEW") == "1")
        val source = com.xjtu.toolbox.demo.DemoLibrarySource(kotlin.time.Clock.System)
        val out = File("build/plan-preview").apply { mkdirs() }
        shot(
            File(out, "recommendations.png"), false,
            afterFirstShot = { scene ->
                val target = scene.semanticsOwners.asSequence()
                    .mapNotNull { it.rootSemanticsNode.clickActionFor("空位 · A01") }.firstOrNull()
                assertTrue(assertNotNull(target, "底栏应显示可点的推荐座位")())
            },
            followUpImage = File(out, "recommendations-selected.png"),
            verify = { scene ->
                val words = scene.semanticsOwners.flatMap { it.rootSemanticsNode.visibleTexts() }
                assertTrue("预约 A01" in words, "点推荐后应选中 A01，实际文本：$words")
                assertTrue("推荐座位" !in words, "选座后底栏应显示座位详情")
            },
        ) { LibraryScreen(source = source, onBack = {}, demo = true) }
        assertNull(source.bookingInfo(), "点推荐只能选座")
    }

    private fun shot(
        file: File,
        dark: Boolean,
        width: Int = 824,
        height: Int = 1830,
        followUpShots: List<Pair<Offset, File>> = emptyList(),
        afterFirstShot: ((ImageComposeScene) -> Unit)? = null,
        followUpImage: File? = null,
        verify: ((ImageComposeScene) -> Unit)? = null,
        content: @Composable () -> Unit,
    ) {
        val owner = object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(width, height, Density(2f)) {
                CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                    XJTUToolBoxTheme(darkModeOverride = if (dark) "dark" else "light") {
                        Box(Modifier.fillMaxSize().background(DzhzTheme.colors.page)) { content() }
                    }
                }
            }
            scene.render(0)
        }
        var time = 0L
        fun capture(output: File) {
            repeat(14) {
                Thread.sleep(250)
                time += 300_000_000L
                SwingUtilities.invokeAndWait { scene.render(time) }
            }
            SwingUtilities.invokeAndWait {
                output.writeBytes(scene.render(time).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        try {
            capture(file)
            if (afterFirstShot != null && followUpImage != null) {
                SwingUtilities.invokeAndWait { afterFirstShot(scene) }
                capture(followUpImage)
            }
            for ((offset, output) in followUpShots) {
                SwingUtilities.invokeAndWait {
                    scene.sendPointerEvent(PointerEventType.Press, offset, timeMillis = time / 1_000_000, type = PointerType.Touch)
                    scene.sendPointerEvent(PointerEventType.Release, offset, timeMillis = time / 1_000_000 + 50, type = PointerType.Touch)
                }
                capture(output)
            }
            if (verify != null) SwingUtilities.invokeAndWait { verify(scene) }
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
        owner.viewModelStore.clear()
    }

    private fun SemanticsNode.clickActionFor(label: String): (() -> Boolean)? {
        if (config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label }) {
            config.getOrNull(SemanticsActions.OnClick)?.action?.let { return it }
        }
        return children.firstNotNullOfOrNull { it.clickActionFor(label) }
    }

    private fun SemanticsNode.visibleTexts(): List<String> =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            children.flatMap { it.visibleTexts() }

    private class SnapshotSource(private val dump: JsonObject) : LibrarySource {
        override val canBook = true
        override val hasSeatPlan = true
        override suspend fun campus() = LibraryCampus.DEFAULT
        override suspend fun switchCampus(campus: LibraryCampus) = campus == LibraryCampus.DEFAULT
        override suspend fun areas(floorCode: String) =
            (dump[floorCode] as? JsonObject).orEmpty().keys.filter { it.isNotEmpty() && it in dump }.associateWith(::nameOf)
        fun seatsOf(code: String) = (dump[code] as? JsonObject).orEmpty().mapNotNull { (id, v) ->
            val a = v as? JsonArray ?: return@mapNotNull null
            if (id.isEmpty() || id == "cancel" || id == "spacecancel" || a.size < 4) return@mapNotNull null
            val n = a.map { it.jsonPrimitive.content.toFloatOrNull() ?: 0f }
            PlanSeat(id, n[0], n[1], n[2], n[3], n.getOrNull(4)?.toInt() ?: PlanSeat.FREE)
        }
        override suspend fun seats(areaCode: String) = SeatResult.Success(seatsOf(areaCode).map { SeatInfo(it.seatId, it.available) }, areaStats())
        override suspend fun seatLayout(areaCode: String) = SeatLayout(seatsOf(areaCode))
        override suspend fun planBase(areaCode: String): ByteArray = loadPlanMap(areaCode)?.let { blankPng(it.w, it.h) } ?: blankPng(1366, 768)
        override suspend fun planTiles(areaCode: String): Map<Int, ByteArray> = emptyMap()
        override suspend fun myBooking() = Result.success(
            MyBookingInfo("C023", "二楼南", "已预约", linkedMapOf("签到" to "x:sign", "中途离开" to "x:leave", "取消预约" to "x:cancel")),
        )
        override suspend fun seatAvailability(qr: LibrarySeatQr) = LibrarySeatStatus.NotFound
        override fun areaStats() = dump.keys.filter(::hasPlanMap).associateWith { code ->
            val s = seatsOf(code)
            AreaStats(s.count { it.available }, s.size)
        }
        override fun areaNameOf(areaCode: String) = nameOf(areaCode)
        override fun floorOfArea(areaCode: String) = dump.entries.firstOrNull { (k, v) -> !hasPlanMap(k) && (v as? JsonObject)?.containsKey(areaCode) == true }?.key
        override fun isForeignArea(areaName: String?) = false
        override suspend fun warmCampusAreas(campus: LibraryCampus) = Unit
        override suspend fun bookSeat(seatId: String, areaCode: String, autoSwap: Boolean) = BookResult(true, "预约成功")
        override suspend fun swapSeat(seatId: String, areaCode: String) = BookResult(true, "换座成功")
        override suspend fun action(actionUrl: String) = BookResult(true, "好")
        override fun restoreCampus(campus: LibraryCampus, onRestored: () -> Unit) = onRestored()
        private fun nameOf(code: String) = mapOf(
            "north2east" to "北楼二层东", "north2elian" to "北楼二层e连", "north2west" to "北楼二层西", "south2" to "南楼二层",
        )[code] ?: code
    }
}

private fun blankPng(w: Int, h: Int): ByteArray {
    val surface = Surface.makeRasterN32Premul(w, h)
    surface.canvas.clear(0xFFFFFFFF.toInt())
    return surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
}
