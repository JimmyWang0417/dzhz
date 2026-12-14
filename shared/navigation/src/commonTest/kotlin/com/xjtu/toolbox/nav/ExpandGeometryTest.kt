package com.xjtu.toolbox.nav

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ExpandGeometryTest {
    private val full = Size(1080f, 2400f)
    private val sources = listOf(
        Rect(32f, 240f, 252f, 460f),
        Rect(720f, 1700f, 1040f, 2160f),
        Rect(48f, 800f, 1032f, 1040f),
    )

    @Test
    fun endpointsAndImmediateExpansion() {
        sources.forEach { source ->
            assertEquals(source, ButtonZoom.window(source, full, 0f))
            assertEquals(Rect(0f, 0f, full.width, full.height), ButtonZoom.window(source, full, 1f))
            assertEquals(source, ExpandOrigins.Origin(source, 24f).bounds)
        }
    }

    @Test
    fun growthAndTravelStayMonotonic() {
        sources.forEach { source ->
            var previous = source
            for (step in 1..1000) {
                val current = ButtonZoom.window(source, full, step / 1000f)
                assertTrue(current.width >= previous.width - 0.001f)
                assertTrue(current.height >= previous.height - 0.001f)
                assertTrue(current.width <= full.width + 0.001f)
                assertTrue(current.height <= full.height + 0.001f)
                assertTrue(abs(current.center.x - full.width / 2f) <= abs(previous.center.x - full.width / 2f) + 0.001f)
                assertTrue(abs(current.center.y - full.height / 2f) <= abs(previous.center.y - full.height / 2f) + 0.001f)
                // 放大收尾是软着陆，最后几帧的差值低于 float 精度，只查 95% 之前
                if (step < 950) assertTrue(current.height < full.height)
                previous = current
            }
        }
    }

    @Test
    fun growthOverlapsFlight() {
        val source = sources.first()
        // 飞到中央时放大已过大半，但还没铺满
        val mid = ButtonZoom.window(source, full, ButtonZoom.FLIGHT_END)
        assertTrue(abs(mid.center.x - full.width / 2f) < 1f && abs(mid.center.y - full.height / 2f) < 1f)
        assertTrue(mid.width > lerpWidth(source, 0.75f))
        assertTrue(mid.width < full.width * 0.95f)
    }

    @Test
    fun growthIsFrontLoaded() {
        // 前四分之一进度就完成三成以上的放大，不把放大压到后半程
        sources.forEach { source ->
            assertTrue(ButtonZoom.window(source, full, 0.25f).width >= lerpWidth(source, 0.3f))
        }
    }

    @Test
    fun crossfadeFollowsWindowSize() {
        // 面板与内容的交叉跟着窗口大小走：窗口还大时面板不能盖上来，窗口还小时内容不能露出来
        val source = sources.first()
        for (step in 0..1000) {
            val u = step / 1000f
            val grown = (ButtonZoom.window(source, full, u).width - source.width) / (full.width - source.width)
            if (grown > 0.46f) assertEquals(0f, ButtonZoom.coverAlpha(u), 0.001f)
            if (grown < 0.08f) assertEquals(0f, ButtonZoom.contentAlpha(u), 0.001f)
        }
    }

    private val screen = Rect(0f, 0f, full.width, full.height)

    /** 按 120 帧每秒把弹簧推 [millis] 毫秒，逐帧交给 [each]。 */
    private fun run(motion: CardMotion, to: Rect, mode: CardMotion.Mode, millis: Int, from: Long = 0L, each: (Rect) -> Unit = {}): Long {
        var now = from
        motion.advance(now, to, mode)
        repeat(millis * 120 / 1000) {
            now += 8_333_333L
            motion.advance(now, to, mode)
            each(motion.rect)
        }
        return now
    }

    @Test
    fun cardOpensFastWithoutOvershoot() {
        sources.forEach { source ->
            val motion = CardMotion(source)
            var previous = source
            var early = source
            var frame = 0
            run(motion, screen, CardMotion.Mode.Open, 900) { rect ->
                // 单调铺满，不比屏幕大
                assertTrue(rect.width >= previous.width - 0.01f && rect.width <= full.width + 0.01f)
                assertTrue(rect.height >= previous.height - 0.01f && rect.height <= full.height + 0.01f)
                previous = rect
                if (++frame == 6) early = rect
            }
            // 起步就在动：50 毫秒时中心已经走了一成以上
            val travel = kotlin.math.hypot(screen.center.x - source.center.x, screen.center.y - source.center.y)
            if (travel > 50f) {
                val moved = kotlin.math.hypot(early.center.x - source.center.x, early.center.y - source.center.y)
                assertTrue(moved > travel * 0.1f)
            }
            assertTrue(motion.settled)
            assertNear(screen, motion.rect)
        }
    }

    @Test
    fun cardIsThrownBeforeItGrows() {
        // 位置领先于大小：100 毫秒时离屏幕中央的距离走完的比例，比宽度长出来的比例大
        val source = sources.first()
        val motion = CardMotion(source)
        run(motion, screen, CardMotion.Mode.Open, 100)
        val rect = motion.rect
        val moved = (rect.center.x - source.center.x) / (screen.center.x - source.center.x)
        val grown = (rect.width - source.width) / (full.width - source.width)
        assertTrue(moved > grown + 0.1f)
    }

    @Test
    fun cardLandsOnTheLiveAnchorWithASmallOvershoot() {
        sources.forEach { source ->
            val motion = CardMotion(screen)
            var narrowest = full.width
            run(motion, source, CardMotion.Mode.Pop, 900) { narrowest = minOf(narrowest, it.width) }
            assertTrue(motion.settled)
            assertNear(source, motion.rect)
            // 落地略缩一下，缩多少只和卡片自己的大小有关
            assertTrue(narrowest >= source.width * (1f - CardMotion.POP_SQUASH) - 0.5f)
        }
        // 途中目标挪走了（首页滚动）：照样落在它的新位置上
        val source = sources.first()
        val moved = source.translate(0f, 600f)
        val motion = CardMotion(screen)
        val at = run(motion, source, CardMotion.Mode.Pop, 120)
        run(motion, moved, CardMotion.Mode.Pop, 900, from = at)
        assertNear(moved, motion.rect)
    }

    @Test
    fun cardTurnsBackWithoutJumping() {
        // 打开到一半就返回：换向那一帧位置不跳
        val source = sources.first()
        val motion = CardMotion(source)
        val at = run(motion, screen, CardMotion.Mode.Open, 120)
        val before = motion.rect
        motion.advance(at + 8_333_333L, source, CardMotion.Mode.Pop)
        val after = motion.rect
        assertTrue(kotlin.math.abs(after.width - before.width) < full.width * 0.05f)
        assertTrue(kotlin.math.abs(after.center.x - before.center.x) < full.width * 0.05f)
    }

    @Test
    fun aStalledFrameDoesNotSkipTheAnimation() {
        // 卡了 300 毫秒的一帧只按一小步算
        val source = sources.first()
        val motion = CardMotion(source)
        motion.advance(0L, screen, CardMotion.Mode.Open)
        motion.advance(300_000_000L, screen, CardMotion.Mode.Open)
        assertTrue(motion.rect.width < source.width + (full.width - source.width) * 0.35f)
    }

    @Test
    fun cardHandoffNeverShowsPageThroughGlass() {
        for (popping in listOf(false, true)) {
            for (step in 0..1000) {
                val grown = step / 1000f
                // 底色没铺满时页面不能垫在下面；卡面开始变薄时页面已经在了
                if (CardZoom.fillAlpha(grown, popping) < 1f) assertEquals(0f, CardZoom.pageAlpha(grown, popping), 0.001f)
                if (CardZoom.veilAlpha(grown, popping) < 1f) assertEquals(1f, CardZoom.pageAlpha(grown, popping), 0.001f)
            }
            assertEquals(1f, CardZoom.veilAlpha(0f, popping), 0.001f)
            assertEquals(0f, CardZoom.veilAlpha(1f, popping), 0.001f)
        }
    }

    private fun assertNear(expected: Rect, actual: Rect) {
        assertEquals(expected.left, actual.left, 1f)
        assertEquals(expected.top, actual.top, 1f)
        assertEquals(expected.right, actual.right, 1f)
        assertEquals(expected.bottom, actual.bottom, 1f)
    }

    @Test
    fun popSettlesThenSquashes() {
        // 返回：两端对齐、飞回原位时速度归零，之后在原位缩一下再回正
        assertEquals(1f, ButtonZoom.popProgress(1f), 0.0001f)
        assertEquals(0f, ButtonZoom.popProgress(ButtonZoom.POP_SETTLE), 0.0001f)
        assertEquals(0f, ButtonZoom.popProgress(0f), 0.0001f)
        val slope = (ButtonZoom.popProgress(ButtonZoom.POP_SETTLE + 0.001f) - 0f) / 0.001f
        assertTrue(slope < 0.1f)
        assertEquals(-ButtonZoom.POP_SQUASH, ButtonZoom.popProgress(ButtonZoom.POP_SETTLE / 2f), 0.0001f)
        val source = sources.first()
        val squashed = ButtonZoom.window(source, full, -ButtonZoom.POP_SQUASH)
        assertEquals(source.center.x, squashed.center.x, 0.01f)
        assertEquals(source.width * (1f - ButtonZoom.POP_SQUASH), squashed.width, 0.01f)
    }

    private fun lerpWidth(source: Rect, fraction: Float) = source.width + (full.width - source.width) * fraction

    @Test
    fun noVelocityBreakAtPhaseBoundaries() {
        val source = sources.first()
        val delta = 0.001f
        for (phase in listOf(ButtonZoom.GROW_START_H, ButtonZoom.GROW_START, ButtonZoom.FLIGHT_END)) {
            val before = ButtonZoom.window(source, full, phase - delta)
            val middle = ButtonZoom.window(source, full, phase)
            val after = ButtonZoom.window(source, full, phase + delta)
            assertTrue(abs((after.width - middle.width) - (middle.width - before.width)) / (delta * full.width) < 0.02f)
            assertTrue(abs((after.height - middle.height) - (middle.height - before.height)) / (delta * full.height) < 0.02f)
            assertTrue(abs((after.center.y - middle.center.y) - (middle.center.y - before.center.y)) / (delta * full.height) < 0.02f)
        }
    }

    // 页面停在栈顶、在动的是别的页（上面刚压进来或刚退走一页）：不为它开转场，照常画
    @Test
    fun aPageAtRestHasNoTransition() {
        ExpandOrigins.clear()
        val card = ExpandOrigins.Origin(sources[0], 24f, snapshot = {})
        assertEquals(ExpandOrigins.Frame.Draw, ExpandOrigins.atRest(card))
        assertEquals(null, ExpandOrigins.contentTransition.value)
        ExpandOrigins.clear()
    }

    // 连按两次返回：上面那页出屏后，下面那页的返回立刻接手；出了屏的那页之后再被叫去画也不画、不重演
    @Test
    fun theNextPageTakesOverOnceTheFirstHasLeft() {
        ExpandOrigins.clear()
        val button = ExpandOrigins.Origin(Rect(900f, 120f, 1020f, 240f), 60f, snapshot = {}, round = true)
        val card = ExpandOrigins.Origin(sources[0], 24f, snapshot = {})
        ExpandOrigins.report(button, 0.2f, full, popping = true, running = true, held = false)
        ExpandOrigins.offScreen(button)
        ExpandOrigins.report(card, 0.98f, full, popping = true, running = true, held = false)
        assertTrue(ExpandOrigins.contentTransition.value?.origin === card)
        assertEquals(ExpandOrigins.Frame.Hide, ExpandOrigins.report(button, 1f, full, popping = true, running = true, held = false))
        assertEquals(ExpandOrigins.Frame.Hide, ExpandOrigins.atRest(button))
        assertTrue(ExpandOrigins.contentTransition.value?.origin === card)
        ExpandOrigins.clear()
    }

    // 返回演完后导航库多报一帧「停稳在栈顶」：这一页已经走了，不能整页画出来
    @Test
    fun aPoppedPageIsNotDrawnAgain() {
        ExpandOrigins.clear()
        val card = ExpandOrigins.Origin(sources[0], 24f, snapshot = {})
        ExpandOrigins.report(card, 0.9f, full, popping = true, running = true, held = false)
        ExpandOrigins.report(card, 0.05f, full, popping = true, running = true, held = false)
        assertEquals(ExpandOrigins.Frame.Hide, ExpandOrigins.atRest(card))
        assertEquals(ExpandOrigins.Frame.Hide, ExpandOrigins.atRest(card))
        // 打开演完后停稳则照常画
        val opened = ExpandOrigins.Origin(sources[1], 24f, snapshot = {})
        ExpandOrigins.report(opened, 0.95f, full, popping = false, running = true, held = false)
        assertEquals(ExpandOrigins.Frame.Draw, ExpandOrigins.atRest(opened))
        ExpandOrigins.clear()
    }
}
