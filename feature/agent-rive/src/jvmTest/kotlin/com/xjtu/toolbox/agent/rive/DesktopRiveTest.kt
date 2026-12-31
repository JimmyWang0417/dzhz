package com.xjtu.toolbox.agent.rive

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import com.xjtu.toolbox.agent.PidaiBeat
import com.xjtu.toolbox.agent.PidaiRigContract
import com.xjtu.toolbox.agent.PidaiRigHost
import com.xjtu.toolbox.agent.PidaiRigInputs
import com.xjtu.toolbox.agent.bot.cast.Kitten
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/** 随包带的本机运行时能加载，每只角色都按契约画得出来。 */
class DesktopRiveTest {

    private fun check(name: String, sided: Boolean) = runBlocking<Unit> {
        val asset = RigAsset("raw/$name.riv")
        val player = DesktopRigPlayer(asset.file())
        val size = IntSize(144, 144)
        fun pose(beat: PidaiBeat, seconds: Float): IntArray {
            player.number(PidaiRigContract.BEAT, PidaiRigContract.code(beat).toFloat())
            repeat((seconds * 60).toInt()) { player.advance(1 / 60f) }
            val bitmap = player.draw(size).asSkiaBitmap()
            Image.makeFromBitmap(bitmap).encodeToData(EncodedImageFormat.PNG)?.let {
                File("build/rig-preview").apply { mkdirs() }.resolve("$name-$beat.png").writeBytes(it.bytes)
            }
            val pixels = checkNotNull(bitmap.readPixels())
            return IntArray(pixels.size / 4) { pixels[it * 4 + 3].toInt() and 0xff }
        }
        try {
            assertTrue(player.sided == sided, "side 属性不对")
            val rest = pose(PidaiBeat.REST, 1f)
            assertTrue(rest.count { it > 200 } > 2_000, "待命时几乎什么都没画")
            assertTrue(rest.count { it == 0 } > 2_000, "四周应该是透明的")
            assertFalse(player.advance(1 / 60f), "待命停不下来，会一直占着 CPU")
            player.fire(PidaiRigContract.POKE)
            assertTrue(player.advance(1 / 60f), "戳了没反应")
            assertNotEquals(rest.toList(), pose(PidaiBeat.STRUGGLE, 0.6f).toList(), "拎起来姿势没变")
        } finally {
            player.close()
        }
        // 同一份素材再开一只：上一只关掉不能把素材带走
        DesktopRigPlayer(asset.file()).apply { advance(0.1f); draw(size); close() }
    }

    @Test
    fun `橘猫`() = check("pidai_cat", sided = true)

    @Test
    fun `早八人`() = check("pidai_sleepy", sided = true)

    @Test
    fun `大肥鱼`() = check("pidai_whale", sided = false)

    /**
     * 在底栏和屏幕边之间跳一趟最短 360 毫秒，走过 2% 开始换姿势，剩下约 310 毫秒：要变得完，
     * 不然落地换成另一只时身子会跳一下。
     */
    @Test
    fun `底栏和边上之间姿势变得完`() = runBlocking<Unit> {
        for (name in listOf("pidai_cat", "pidai_sleepy", "pidai_whale")) {
            val player = DesktopRigPlayer(RigAsset("raw/$name.riv").file())
            fun pose(beat: PidaiBeat, seconds: Float): ByteArray {
                player.number(PidaiRigContract.BEAT, PidaiRigContract.code(beat).toFloat())
                repeat((seconds * 60).toInt()) { player.advance(1 / 60f) }
                return checkNotNull(player.draw(IntSize(144, 144)).asSkiaBitmap().readPixels())
            }
            fun difference(a: ByteArray, b: ByteArray) = a.indices.sumOf { kotlin.math.abs((a[it].toInt() and 255) - (b[it].toInt() and 255)).toLong() }.toDouble() / a.size
            try {
                pose(PidaiBeat.REST, 1f)
                if (player.sided) player.number(PidaiRigContract.SIDE, 1f)
                for (to in listOf(PidaiBeat.PEEK, PidaiBeat.REST)) {
                    val landed = pose(to, 0.3f)
                    val settled = pose(to, 1f)
                    assertTrue(difference(landed, settled) < 0.5, "$name 变成 $to 落地时还差 ${difference(landed, settled)}")
                }
            } finally {
                player.close()
            }
        }
    }

    /** 加载好之前不报就绪；就绪之后画面上真有东西，没报失败。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `贴到界面上`() {
        var ready = false
        var failed = false
        installPidaiRive()
        val rig = PidaiRigHost.renderers.getValue(Kitten.id)
        val inputs = PidaiRigInputs({ PidaiBeat.REST }, { null }, { null }, { 0 }, { 0 }, { 0f })
        val clock = StandardTestDispatcher()
        val scene = ImageComposeScene(144, 144, Density(1f), coroutineContext = clock) {
            rig.Render(inputs, Modifier.fillMaxSize(), onReady = { ready = true }, onFailed = { failed = true })
        }
        try {
            // 素材在后台线程读，按真实时间等
            val start = TimeSource.Monotonic.markNow()
            var after = 0
            while (after < 5 && start.elapsedNow().inWholeSeconds < 20) {
                Thread.sleep(16)
                clock.scheduler.advanceTimeBy(40)
                clock.scheduler.runCurrent()
                scene.render(System.nanoTime()).close()
                if (ready) after++
            }
            assertFalse(failed, "报了失败")
            assertTrue(ready, "一直没就绪")
            val pixels = checkNotNull(Bitmap.makeFromImage(scene.render(System.nanoTime())).readPixels())
            assertTrue((3 until pixels.size step 4).count { pixels[it] != 0.toByte() } > 2_000, "界面上没画出来")
        } finally {
            scene.close()
        }
    }
}
