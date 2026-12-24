package com.xjtu.toolbox.library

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
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File
import javax.swing.SwingUtilities
import kotlin.test.Test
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

    private fun shot(file: File, dark: Boolean, width: Int = 824, height: Int = 1830, content: @Composable () -> Unit) {
        val owner = object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(width, height, Density(2f)) {
                CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                    XJTUToolBoxTheme(darkModeOverride = if (dark) "dark" else "light") {
                        Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) { content() }
                    }
                }
            }
            scene.render(0)
        }
        repeat(14) { i ->
            Thread.sleep(250)
            SwingUtilities.invokeAndWait { scene.render((i + 1) * 300_000_000L) }
        }
        SwingUtilities.invokeAndWait {
            file.writeBytes(scene.render(6_000_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            scene.close()
        }
        owner.viewModelStore.clear()
    }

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
