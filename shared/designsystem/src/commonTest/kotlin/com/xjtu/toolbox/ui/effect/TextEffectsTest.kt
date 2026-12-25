package com.xjtu.toolbox.ui.effect

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TextEffectsTest {
    @Test fun emojiStayWhole() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        val flag = "\uD83C\uDDE8\uD83C\uDDF3"
        val wave = "\uD83D\uDC4B\uD83C\uDFFD"
        assertEquals(listOf("查", family, flag, flag, wave, "e\u0301", "1\uFE0F\u20E3", "a"),
            graphemes("查$family$flag$flag${wave}e\u03011\uFE0F\u20E3a"))
        assertEquals(emptyList(), graphemes(""))
    }

    @Test fun halfAnEmojiWaitsForTheRest() {
        assertEquals("好 的", singleLine("好\r\n的\uD83D"))
        assertEquals("a", singleLine("a\u200D"))
    }

    private class Answer(settledBlocks: Int = 0) {
        val queue = RevealQueue().also { it.active = true; it.settledBlocks = settledBlocks }
        val blocks = ArrayList<BlurRevealState>()

        fun block(length: Int) { blocks += BlurRevealState(queue, blocks.size).also { queue.attach(it.timeline); it.measured(length) } }
        fun run(frames: Int) = repeat(frames) { queue.advance(0.016f) }
        fun progress(block: Int, glyph: Int) = blocks[block].timeline.progress(glyph, queue.clock)
        fun shown(block: Int) = blocks[block].timeline.let { it.settled }
    }

    @Test fun onlyTheNewTailMoves() {
        val answer = Answer(settledBlocks = 1)
        answer.block(20)
        assertTrue(!answer.queue.busy)
        answer.blocks[0].measured(24)
        assertEquals(1f, answer.progress(0, 19)); assertEquals(0f, answer.progress(0, 20))
        answer.run(60)
        assertTrue(!answer.queue.busy); assertEquals(24, answer.shown(0))
    }

    @Test fun shrinkingTextDoesNotReplay() {
        val answer = Answer()
        // 「**粗」收尾成「粗」：变短以后再长，只有长出来的算新字
        answer.block(12); answer.run(60)
        answer.blocks[0].measured(9); assertTrue(!answer.queue.busy)
        answer.blocks[0].measured(10); assertEquals(1f, answer.progress(0, 8)); assertEquals(0f, answer.progress(0, 9))
    }

    /** 三段同时到：后一段的第一个字不早于前一段的最后一个字。 */
    @Test fun paragraphsComeOutInReadingOrder() {
        val answer = Answer()
        repeat(3) { answer.block(40) }
        repeat(200) {
            answer.run(1)
            for (i in 0..1) if (answer.progress(i + 1, 0) > 0f) assertTrue(answer.progress(i, 39) > 0f, "第 ${i + 2} 段先出来了")
        }
        assertTrue(!answer.queue.busy)
    }

    /** 每秒来 60 到 480 个字，落后的始终只有零点几秒的量。 */
    @Test fun revealKeepsUpWithTheStream() {
        for (perFrame in listOf(1, 4, 8)) {
            val answer = Answer()
            var total = 0
            repeat(6) { answer.block(0); repeat(60) {
                total += perFrame
                val last = answer.blocks.last()
                last.measured((it + 1) * perFrame)
                answer.run(1)
                assertTrue(answer.blocks.sumOf { b -> b.timeline.waiting } <= perFrame * 62 * 0.3f + 2, "每帧 $perFrame 个字时落后太多")
            } }
            answer.run(70)
            assertEquals(total, answer.blocks.indices.sumOf(answer::shown))
        }
    }

    /** 前面的段收尾时换了种类（一段文字变成表格）：后面已经放出来了，不回头重演。 */
    @Test fun aBlockThatChangesKindDoesNotReplay() {
        val answer = Answer()
        answer.block(5); answer.block(5); answer.run(80)
        val table = BlurRevealState(answer.queue, 0)
        answer.queue.attach(table.timeline); table.measured(1)
        assertEquals(1f, table.head)
    }

    @Test fun aBigChunkComesOutAtASteadyPace() {
        val line = StreamLine(emptyList())
        line.update(graphemes("一下子收到一大段文字也不会一起冒出来"))
        val counts = (1..60).map { line.advance(0.015f); line.text.length }
        assertTrue(counts.zipWithNext().all { (a, b) -> b - a in 0..1 }, "$counts")
        assertEquals("一下子收到一大段文字也不会一起冒出来", line.text)
        repeat(100) { line.advance(0.015f) }
        assertTrue(!line.busy)
    }

    @Test fun correctionsReplaceFromTheChange() {
        val line = StreamLine(graphemes("正在查课表"))
        line.update(graphemes("正在查成绩"))
        assertEquals("正在查", line.text)
        repeat(100) { line.advance(0.015f) }
        assertEquals("正在查成绩", line.text)
    }
}
