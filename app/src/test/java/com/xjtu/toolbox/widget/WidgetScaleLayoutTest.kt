package com.xjtu.toolbox.widget

import android.app.Application
import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import com.xjtu.toolbox.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 小组件按实际尺寸放大（#891）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class WidgetScaleLayoutTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    /** 走 [WidgetScale.apply] 的布局。 */
    private val scaled = listOf(
        R.layout.widget_notice, R.layout.widget_notice_row,
        R.layout.widget_todo, R.layout.widget_todo_row,
        R.layout.widget_campus_card,
        R.layout.widget_schedule_2x2, R.layout.widget_schedule_4x2,
        R.layout.widget_schedule_course_item, R.layout.widget_schedule_course_accent_item,
    )

    @Test
    fun `按高度放大，放大后不窄于最小宽度，有上限`() {
        assertEquals(1f, WidgetScale.ratio(170f, 170f, 2, 110f))
        assertEquals(1.5f, WidgetScale.ratio(300f, 300f, 2, 110f), 0.001f)
        // 默认 3 格宽的通知被缩成 2 格：按高度放大，不因宽度少一格而不放大
        assertEquals(1.6f, WidgetScale.ratio(340f, 340f, 2, 180f), 0.001f)
        // 窄而高：放大后宽度不能小于最小宽度
        assertEquals(1.2f, WidgetScale.ratio(216f, 400f, 2, 180f), 0.001f)
        assertEquals(1f, WidgetScale.ratio(0f, 0f, 2, 110f))
    }

    @Test
    fun `有尺寸的控件都带 id，否则放大时改不到`() {
        val offenders = scaled.flatMap { layout ->
            val specs = mutableListOf<WidgetScale.Spec>()
            WidgetScale.collect(WidgetScale.inflate(context, layout), specs)
            specs.filter { it.id == View.NO_ID && it.sized }
                .map { context.resources.getResourceEntryName(layout) }
        }
        assertTrue("这些布局里有不带 id 的控件设了字号、边距或固定宽高：$offenders", offenders.isEmpty())
    }

    @Test
    fun `列表行数随高度增加，有上限`() {
        val phone = WidgetScale.rows(context, R.layout.widget_notice, R.id.widget_notice_list, 260f, 180f, 1f)
        val tall = WidgetScale.rows(context, R.layout.widget_todo, R.id.widget_todo_list, 260f, 360f, 1f)
        val huge = WidgetScale.rows(context, R.layout.widget_todo, R.id.widget_todo_list, 260f, 2000f, 1f)
        assertTrue("手机 3×2 应放 4 行左右，实际 $phone", phone in 3..5)
        assertTrue("拉高一倍应多放几行，实际 $tall", tall >= phone * 2 - 1)
        assertEquals(WidgetScale.MAX_ROWS, huge)
        // 放大后每行变高，同样的尺寸放的行数相应变少
        val scaledRows = WidgetScale.rows(context, R.layout.widget_todo, R.id.widget_todo_list, 520f, 360f, 2f)
        assertEquals(phone, scaledRows)
        assertEquals(4, WidgetScale.rows(context, R.layout.widget_todo, R.id.widget_todo_list, 0f, 0f, 1f))
    }

    @Test
    @Config(qualifiers = "sw600dp")
    fun `放大改写字号、内边距和固定宽高`() {
        val views = RemoteViews(context.packageName, R.layout.widget_todo_row)
        WidgetScale.apply(context, views, R.layout.widget_todo_row, 1.5f)
        val base = WidgetScale.inflate(context, R.layout.widget_todo_row)
        val applied = views.apply(context, FrameLayout(context))

        val baseTitle = base.findViewById<TextView>(R.id.widget_todo_title).textSize
        assertEquals(baseTitle * 1.5f, applied.findViewById<TextView>(R.id.widget_todo_title).textSize, 0.5f)
        val baseAccent = base.findViewById<View>(R.id.widget_todo_accent).layoutParams.height
        assertEquals(baseAccent * 1.5f, applied.findViewById<View>(R.id.widget_todo_accent).layoutParams.height.toFloat(), 1f)
    }

    @Test
    fun `手机上不改写尺寸（HyperOS 桌面吃不下这批动作）`() {
        val views = RemoteViews(context.packageName, R.layout.widget_todo_row)
        WidgetScale.apply(context, views, R.layout.widget_todo_row, 1.5f)
        val base = WidgetScale.inflate(context, R.layout.widget_todo_row)
        val applied = views.apply(context, FrameLayout(context))
        assertEquals(base.findViewById<TextView>(R.id.widget_todo_title).textSize, applied.findViewById<TextView>(R.id.widget_todo_title).textSize, 0.01f)
    }

    @Test
    @Config(qualifiers = "sw600dp")
    fun `缩回比例 1 时在旧视图上写回原尺寸`() {
        val base = WidgetScale.inflate(context, R.layout.widget_todo_row)
        val big = RemoteViews(context.packageName, R.layout.widget_todo_row).also { WidgetScale.apply(context, it, R.layout.widget_todo_row, 1.6f) }
        val view = big.apply(context, FrameLayout(context))
        // 桌面对同一布局走 reapply，不会重新 inflate
        RemoteViews(context.packageName, R.layout.widget_todo_row).also { WidgetScale.apply(context, it, R.layout.widget_todo_row, 1f) }
            .reapply(context, view)
        assertEquals(base.findViewById<TextView>(R.id.widget_todo_title).textSize, view.findViewById<TextView>(R.id.widget_todo_title).textSize, 0.5f)
        assertEquals(base.findViewById<View>(R.id.widget_todo_accent).layoutParams.height, view.findViewById<View>(R.id.widget_todo_accent).layoutParams.height)
    }

    @Test
    fun `重建列表前清空，reapply 不会把新行接在旧行后面`() {
        fun build(n: Int) = RemoteViews(context.packageName, R.layout.widget_todo).apply {
            removeAllViews(R.id.widget_todo_list)
            repeat(n) { addView(R.id.widget_todo_list, RemoteViews(context.packageName, R.layout.widget_todo_row)) }
        }
        val view = build(3).apply(context, FrameLayout(context))
        build(1).reapply(context, view)
        assertEquals(1, view.findViewById<android.view.ViewGroup>(R.id.widget_todo_list).childCount)
    }
}
