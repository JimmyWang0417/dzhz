package com.xjtu.toolbox.widget

import android.appwidget.AppWidgetHostView
import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.StackView
import android.widget.TextView
import com.xjtu.toolbox.R
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.util.CampusZoneId
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class StackWidgetTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val selected = listOf(StackWidgetCard.TODO, StackWidgetCard.BALANCE)

    @Test
    fun savesAnIndependentSubsetAndOrderForEachWidget() {
        StackWidgetPreferences(context).apply {
            save(101, selected)
            save(102, selected.reversed())
            assertEquals(selected, cards(101))
            assertEquals(selected.reversed(), cards(102))
            restore(intArrayOf(101, 102), intArrayOf(102, 103))
            assertEquals(StackWidgetCard.DEFAULT, cards(101))
            assertEquals(selected, cards(102))
            assertEquals(selected.reversed(), cards(103))
            remove(intArrayOf(102))
            assertEquals(StackWidgetCard.DEFAULT, cards(102))
        }
        assertEquals(selected, StackWidgetCard.decode("todo,unknown,balance,todo"))
        assertNull(StackWidgetCard.fromKey("settings"))
    }

    @Test
    fun remoteViewsRenderAndAdvanceInTheConfiguredOrder() {
        val order = selected + StackWidgetCard.SCHEDULE
        val view = StackWidgetUpdater.build(context, 101, order, stackWidgetExamplePages(context))
            .apply(context, AppWidgetHostView(context))
        view.measure(
            MeasureSpec.makeMeasureSpec(340, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(150, MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 340, 150)
        assertEquals(R.id.widget_stack_surface, view.id)
        assertTrue(view.clipToOutline)
        val rightCover = view.findViewById<View>(R.id.widget_stack_cover_right)
        val topCover = view.findViewById<View>(R.id.widget_stack_cover_top)
        assertTrue(rightCover.width > 0 && !rightCover.isClickable)
        assertTrue(topCover.height > 0 && !topCover.isClickable)
        val stack = view.findViewById<StackView>(R.id.widget_stack_pages)
        assertEquals(340, stack.width)
        assertEquals(150, stack.height)
        assertEquals(3, stack.adapter.count)
        fun swipe(from: Float, to: Float) {
            val downTime = SystemClock.uptimeMillis()
            fun send(action: Int, y: Float, elapsed: Long) {
                val event = MotionEvent.obtain(downTime, downTime + elapsed, action, 150f, y, 0)
                try {
                    stack.dispatchTouchEvent(event)
                } finally {
                    event.recycle()
                }
            }
            send(MotionEvent.ACTION_DOWN, from, 0)
            send(MotionEvent.ACTION_MOVE, (from + to) / 2, 60)
            send(MotionEvent.ACTION_MOVE, to, 120)
            send(MotionEvent.ACTION_UP, to, 140)
        }
        fun currentText(): String {
            val index = stack.displayedChild % stack.adapter.count
            val card = stack.adapter.getItem(index) as RemoteViews
            val row = card.apply(context, FrameLayout(context))
            for ((width, height) in listOf(250 to 110, 340 to 150)) {
                row.measure(
                    MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST),
                )
                assertEquals(width, row.measuredWidth)
                assertEquals(height, row.measuredHeight)
            }
            val textId = when (order[index]) {
                StackWidgetCard.TODO -> R.id.widget_todo_title
                StackWidgetCard.BALANCE -> R.id.widget_card_balance
                StackWidgetCard.SCHEDULE -> R.id.widget_course_desc
                StackWidgetCard.BUS -> R.id.widget_todo_title
            }
            return row.findViewById<TextView>(textId).text.toString()
        }
        assertEquals("实验报告", currentText())
        swipe(from = 25f, to = 125f)
        assertEquals("¥42.00", currentText())
        stack.showNext()
        assertEquals("高等数学", currentText())
        stack.showNext()
        assertEquals("实验报告", currentText())
        swipe(from = 125f, to = 25f)
        assertEquals("高等数学", currentText())
    }

    @Test
    fun balancePageFitsItsOriginalMealTotalsInACompactSlot() {
        val page = stackWidgetExamplePages(context, 225f, 99f).getValue(StackWidgetCard.BALANCE)
            .apply(context, FrameLayout(context)) as ViewGroup
        page.measure(MeasureSpec.makeMeasureSpec(225, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(99, MeasureSpec.EXACTLY))
        page.layout(0, 0, 225, 99)
        val spending = page.findViewById<TextView>(R.id.widget_card_today)
        val bounds = Rect(0, 0, spending.width, spending.height)
        page.offsetDescendantRectToMyCoords(spending, bounds)
        assertTrue(spending.text.endsWith("晚 5.50"))
        assertTrue("Spending totals clipped: $bounds", bounds.bottom <= page.height - page.paddingBottom)
    }

    @Test
    fun publicationFailureDoesNotBlockAnotherInstanceOrCountAsSuccess() {
        val attempted = mutableListOf<Int>()
        val published = StackWidgetUpdater.publishInstances(listOf(101, 102), isCurrent = { true }) { id ->
            attempted.add(id)
            check(id != 101) { "launcher rejected this instance" }
        }
        assertEquals(listOf(101, 102), attempted)
        assertEquals(setOf(102), published)
    }

    @Test
    fun staleAccountStopsPublicationAndOnlyReportsAlreadyPublishedInstances() {
        var current = true
        val published = StackWidgetUpdater.publishInstances(listOf(101, 102), isCurrent = { current }) {
            assertEquals(101, it)
            current = false
        }
        assertEquals(setOf(101), published)
        assertEquals(emptySet<Int>(), StackWidgetUpdater.publishInstances(listOf(102), { false }) {
            error("A stale update must never submit the widget")
        })
    }

    @Test
    fun refreshesAtTheEarliestCourseTodoRetryOrMidnight() {
        val now = LocalDateTime.of(2026, 12, 17, 8, 50)
        fun millis(time: LocalDateTime) = time.atZone(CampusZoneId).toInstant().toEpochMilli()
        val courses = listOf(
            WidgetCourse("第一节", "", 8 * 60, 9 * 60, 0),
            WidgetCourse("第二节", "", 9 * 60 + 10, 10 * 60, 0),
        )
        val courseEnd = millis(now.plusMinutes(10))
        val todo = millis(now.plusMinutes(4))
        val retry = millis(now.plusMinutes(1))
        assertEquals(courseEnd, StackWidgetUpdater.nextRefreshAt(now, courses, null, null))
        assertEquals(todo + 1_000, StackWidgetUpdater.nextRefreshAt(now, courses, todo, null))
        assertEquals(retry, StackWidgetUpdater.nextRefreshAt(now, courses, todo, retry))
        assertEquals(
            millis(now.toLocalDate().plusDays(1).atStartOfDay()),
            StackWidgetUpdater.nextRefreshAt(now, emptyList(), null, null),
        )
    }
}

internal fun stackWidgetExamplePages(
    context: Context, width: Float = 306f, height: Float = 135f,
): Map<StackWidgetCard, RemoteViews> {
    val now = LocalDateTime.of(2026, 12, 17, 19, 6).atZone(CampusZoneId).toInstant().toEpochMilli()
    val date = WidgetTwoDayData(
        "17", "12月", "周四", "第 16 周",
        today = listOf(WidgetCourse("高等数学", "教学楼 207", 840, 930, 0xFF5681DB.toInt())),
        tomorrow = listOf(WidgetCourse("大学物理", "教学楼 305", 480, 570, 0xFF8C5BC2.toInt())),
        todayEmpty = EmptyState("今天没课"),
        tomorrowEmpty = EmptyState("明天没课"),
    )
    val todos = listOf(
        InboxItem("1", "manual", "实验课", "实验报告", expiresAt = now + 3 * 60 * 60 * 1000),
        InboxItem("2", "manual", "英语", "完成阅读", expiresAt = now + 24 * 60 * 60 * 1000),
    )
    return mapOf(
        StackWidgetCard.SCHEDULE to ScheduleWidgetUpdater.buildStackPage(context, date, width, height, 1f),
        StackWidgetCard.TODO to TodoWidgetUpdater.buildContent(context, todos, now, width, height, 1f),
        StackWidgetCard.BALANCE to CampusCardWidgetUpdater.buildStackPage(
            context, CampusCardWidgetUpdater.Content(42f, 18.5f, 4f, 9f, 5.5f, now), height, 1f,
        ),
    )
}
