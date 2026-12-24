package com.xjtu.toolbox.agent

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PidaiRigDriverTest {

    private var beat = PidaiBeat.REST
    private var gaze: Offset? = null
    private var glance: PidaiGlance? = null
    private var pokes = 0
    private var kicks = 0
    private var voice = 0f

    private val values = mutableMapOf<String, Float>()
    private val fired = mutableListOf<String>()
    private var writes = 0

    private var aim: Offset? = null

    private val inputs = PidaiRigInputs({ beat }, { gaze }, { glance }, { pokes }, { kicks }, { voice }, { aim })

    private fun driver(blinkGap: Float = 1_000f, sided: Boolean = false) = PidaiRigDriver(
        object : PidaiRigSink {
            override fun number(name: String, value: Float) {
                values[name] = value
                writes++
            }

            override fun fire(name: String) {
                fired += name
                writes++
            }
        },
        sided = sided,
        blinkGap = { blinkGap },
    )

    /** 按 60fps 走 [seconds] 秒，返回最后一步是否还在动。 */
    private fun PidaiRigDriver.run(seconds: Float): Boolean {
        var active = false
        repeat((seconds * 60).toInt()) { active = step(1f / 60f, inputs) }
        return active
    }

    @Test
    fun `新实例第一步就把当前节拍和归零的视线音量发出去`() {
        beat = PidaiBeat.THINKING
        driver().step(0f, inputs)
        assertEquals(mapOf("beat" to 5f, "gazeX" to 0f, "gazeY" to 0f, "voice" to 0f), values)
    }

    @Test
    fun `扒在哪边看它朝哪里探，被别处吸引目光时不翻面`() {
        val d = driver(sided = true)
        beat = PidaiBeat.PEEK
        aim = Offset(-0.7f, 0f)
        d.run(0.5f)
        assertEquals(1f, values["side"])
        gaze = Offset(1f, 0f)
        d.run(0.5f)
        assertEquals(1f, values["side"])
        beat = PidaiBeat.DANGLE
        aim = Offset(-0.8f, 0f)
        d.run(0.5f)
        beat = PidaiBeat.PEEK
        aim = Offset(0.7f, 0f)
        d.run(0.5f)
        assertEquals(-1f, values["side"])
    }

    @Test
    fun `踱步时去看手指，身子还朝着走的方向`() {
        val d = driver(sided = true)
        beat = PidaiBeat.WALK
        aim = Offset(-0.8f, 0f)
        d.run(0.5f)
        assertEquals(-1f, values["side"])
        gaze = Offset(1f, 0f)
        d.run(0.5f)
        assertEquals(1f, values["gazeX"])
        assertEquals(-1f, values["side"])
        // 往回走才掉头
        aim = Offset(0.8f, 0f)
        d.run(0.1f)
        assertEquals(1f, values["side"])
    }

    @Test
    fun `素材没有分左右就不写`() {
        beat = PidaiBeat.PEEK
        aim = Offset(-0.7f, 0f)
        driver().run(0.5f)
        assertFalse("side" in values)
    }

    @Test
    fun `每个节拍的编号互不相同`() {
        assertEquals(PidaiBeat.entries.size, PidaiBeat.entries.map(PidaiRigContract::code).toSet().size)
    }

    @Test
    fun `待命且没有输入时不再写属性，状态机才能停帧`() {
        val d = driver()
        d.run(0.5f)
        writes = 0
        assertFalse(d.run(20f))
        assertEquals(0, writes)
    }

    @Test
    fun `视线平滑跟过去，到位后停写，松手后回正`() {
        val d = driver()
        d.run(0.1f)
        gaze = Offset(-1f, 0.5f)
        assertTrue(d.step(1f / 60f, inputs))
        assertTrue(values.getValue("gazeX") in -0.9f..-0.01f, "第一帧不应直接跳到目标")
        assertFalse(d.run(2f))
        assertEquals(-1f, values["gazeX"])
        assertEquals(0.5f, values["gazeY"])
        writes = 0
        d.run(1f)
        assertEquals(0, writes)
        gaze = null
        d.run(2f)
        assertEquals(0f, values["gazeX"])
        assertEquals(0f, values["gazeY"])
    }

    @Test
    fun `越界和非数的输入被挡住`() {
        val d = driver()
        beat = PidaiBeat.LISTEN
        gaze = Offset(5f, Float.NaN)
        voice = 9f
        d.run(2f)
        assertEquals(1f, values["gazeX"])
        assertEquals(0f, values["gazeY"])
        assertEquals(1f, values["voice"])
        voice = Float.NaN
        d.run(2f)
        assertEquals(0f, values["voice"])
    }

    @Test
    fun `音量只在倾听时送出，离开倾听后归零`() {
        val d = driver()
        voice = 0.8f
        d.run(1f)
        assertEquals(0f, values["voice"])
        beat = PidaiBeat.LISTEN
        assertTrue(d.run(1f), "倾听期间要一直跟着音量")
        assertEquals(0.8f, values["voice"])
        beat = PidaiBeat.TRANSCRIBE
        assertFalse(d.run(1f))
        assertEquals(0f, values["voice"])
    }

    @Test
    fun `同一节拍连戳每下都触发，组合之前的戳不补`() {
        pokes = 7
        kicks = 2
        val d = driver()
        d.run(0.1f)
        assertEquals(emptyList(), fired)
        beat = PidaiBeat.TAP
        pokes = 8
        d.run(0.1f)
        pokes = 9
        d.run(0.1f)
        assertEquals(listOf("poke", "poke"), fired)
        beat = PidaiBeat.COMET
        kicks = 3
        d.run(0.1f)
        assertEquals("kick", fired.last())
    }

    @Test
    fun `瞟一眼到时自动回正，手指视线优先`() {
        val d = driver()
        d.run(0.1f)
        glance = PidaiGlance(1f, 0f, serial = 1)
        d.run(0.8f)
        assertEquals(1f, values["gazeX"])
        gaze = Offset(-1f, 0f)
        d.run(0.2f)
        assertTrue(values.getValue("gazeX") < 0f)
        gaze = null
        d.run(2f)
        assertEquals(0f, values["gazeX"])
    }

    @Test
    fun `补画一帧不改变当前音量`() {
        val d = driver()
        beat = PidaiBeat.LISTEN
        voice = 0.6f
        d.run(3f)
        val before = values.toMap()
        d.repaint()
        assertEquals(before, values.toMap())
    }

    @Test
    fun `只在待命时眨眼`() {
        val d = driver(blinkGap = 1f)
        d.run(3.5f)
        assertEquals(3, fired.count { it == "blink" })
        fired.clear()
        beat = PidaiBeat.THINKING
        d.run(5f)
        assertEquals(emptyList(), fired)
    }

    @Test
    fun `素材缺属性或类型不对时报出来，多余的属性不管`() {
        val good = PidaiRigContract.properties
        assertEquals(emptySet(), PidaiRigContract.missing(good + ("extra" to null)))
        assertEquals(setOf("poke"), PidaiRigContract.missing(good - "poke"))
        assertEquals(setOf("beat"), PidaiRigContract.missing(good + ("beat" to PidaiRigContract.Kind.TRIGGER)))
        assertEquals(good.keys, PidaiRigContract.missing(emptyMap()))
    }
}
