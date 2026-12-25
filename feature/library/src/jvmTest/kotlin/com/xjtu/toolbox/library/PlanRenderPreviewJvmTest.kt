package com.xjtu.toolbox.library

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import javax.swing.SwingUtilities
import kotlin.test.Test

/**
 * 重绘平面图出图自查（改了标注或 [PlanAlign] 之后看效果）。平时跳过；要出图时：
 *
 *     $env:LIB_SEATS_DUMP = '<lib_seats.json 路径>'   # 座位快照，格式见 docs/library-plan.md
 *     ./gradlew :feature:library:jvmTest --tests '*PlanRenderPreviewJvmTest*'
 *
 * 每个区域在 build/plan-preview/ 下出两张：全景（`<区域>.png`）和放大到细看档（`<区域>-detail.png`），竖屏手机视口。
 */
@OptIn(ExperimentalComposeUiApi::class)
class PlanRenderPreviewJvmTest {
    @Test
    fun renderAll() {
        val dumpPath = System.getenv("LIB_SEATS_DUMP")
        org.junit.Assume.assumeTrue("出图工具：设 LIB_SEATS_DUMP 指向座位快照才跑", dumpPath != null)
        dumpPath!!
        val dump = Json.parseToJsonElement(File(dumpPath).readText()) as JsonObject
        val out = File("build/plan-preview").apply { mkdirs() }
        val only = System.getenv("LIB_PLAN_AREAS")?.split(',')?.map { it.trim() }?.toSet()
        for (area in PLAN_MAP_AREAS) {
            if (only != null && area !in only) continue
            val seats = (dump[area] as? JsonObject).orEmpty().mapNotNull { (id, v) ->
                val a = v as? JsonArray ?: return@mapNotNull null
                if (id.isEmpty() || id == "cancel" || id == "spacecancel" || a.size < 4) return@mapNotNull null
                val n = a.map { it.jsonPrimitive.content.toFloatOrNull() ?: 0f }
                PlanSeat(id, n[0], n[1], n[2], n[3], n.getOrNull(4)?.toInt() ?: PlanSeat.FREE)
            }
            val scene = kotlinx.coroutines.runBlocking { loadPlanScene(area, SeatLayout(seats), null) } ?: continue
            render(scene, File(out, "$area.png"), zoom = 1f)
            render(scene, File(out, "$area-detail.png"), zoom = 0f)
        }
    }

    /** [zoom] 为 0 时放大到刚进细看档。 */
    private fun render(scene: PlanScene, file: File, zoom: Float) = SwingUtilities.invokeAndWait {
        val w = 1080
        val h = 1680
        val density = 2.75f
        val t = PlanTransform()
        t.updateViewport(IntSize(w, h))
        t.bind(scene.map.area, scene.map.w, scene.map.h, scene.bounds, scene.quarterTurnsFor(IntSize(w, h)), clipToHome = true)
        if (zoom == 0f) t.zoomAround(scene.detailScale(density) * 1.05f, Offset(w / 2f, h / 2f))
        val ui = ImageComposeScene(w, h, Density(density)) {
            XJTUToolBoxTheme(darkModeOverride = "light") {
                val pal = rememberPlanPalette()
                val icons = rememberPlanIcons()
                val measurer = rememberTextMeasurer(cacheSize = 256)
                val picks = remember { emptyList<PlanSeat>() }
                Canvas(Modifier.fillMaxSize()) {
                    drawRedrawnPlan(scene, t, pal, icons, measurer, scene.seats.firstOrNull()?.seatId, emptySet(), picks)
                }
            }
        }
        val img: Image = ui.render()
        file.writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        ui.close()
    }
}
