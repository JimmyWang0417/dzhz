package com.xjtu.toolbox.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.util.SizeF
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.annotation.LayoutRes
import androidx.core.os.BundleCompat
import com.xjtu.toolbox.R
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * 小组件按实例的实际尺寸排版，并把内容等比放大。
 *
 * 布局的字号、边距按手机格子写；平板、折叠屏的格子大近一倍，不放大的话内容缩在一角、
 * 下面大片空白（#891）。做法是在本进程把布局 inflate 一次，记下每个**带 id** 的控件的字号、
 * 内外边距和固定宽高，再按比例用 RemoteViews 改写。没有 id 的控件改不到，
 * 所以这些布局里有尺寸的控件都要带 id（[WidgetScaleLayoutTest] 守着）。
 */
internal object WidgetScale {
    /** 手机上一格的边长（取宽松值）。 */
    private const val CELL_DP = 100f
    private const val MAX = 1.6f

    /** `RemoteViews(Map)` 最多收 16 个尺寸。 */
    private const val MAX_SIZES = 16

    /**
     * 桌面在横竖屏下给这个实例的各个尺寸（dp）。拿不到列表时退回最小宽高，都没有返回空。
     */
    fun sizes(manager: AppWidgetManager, id: Int): List<SizeF> {
        val options = runCatching { manager.getAppWidgetOptions(id) }.getOrNull() ?: return emptyList()
        BundleCompat.getParcelableArrayList(options, AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
            ?.distinct()?.take(MAX_SIZES)?.takeIf { it.isNotEmpty() }?.let { return it }
        val w = optionDp(options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH))
        val h = optionDp(options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT))
        return if (w > 0 && h > 0) listOf(SizeF(w.toFloat(), h.toFloat())) else emptyList()
    }

    /**
     * 每个尺寸排一份，交给桌面按当下尺寸挑；不知道尺寸时传 0 排一份（比例按 1 算）。
     */
    fun responsive(manager: AppWidgetManager, id: Int, build: (widthDp: Float, heightDp: Float) -> RemoteViews): RemoteViews {
        val sizes = sizes(manager, id)
        return when (sizes.size) {
            0 -> build(0f, 0f)
            1 -> build(sizes[0].width, sizes[0].height)
            else -> RemoteViews(sizes.associateWith { build(it.width, it.height) })
        }
    }

    /** 横竖屏里最小的那个尺寸下的比例。给列表项用：桌面不按尺寸挑集合视图的条目。 */
    fun smallest(context: Context, manager: AppWidgetManager, id: Int): Float {
        val sizes = sizes(manager, id).ifEmpty { return 1f }
        return of(context, manager, id, sizes.minOf { it.width }, sizes.minOf { it.height })
    }

    /**
     * 放大比例，只在平板、折叠屏（最短边 ≥ 600dp）上生效：手机上把卡片拉高是想多看几行，不是想要大字。
     * 按高度比「目标行数 × 手机格子」算——宽度随用户拖动差很多（通知默认 3 格，常被缩成 2 格），
     * 再限制放大后的宽度不窄于组件声明的最小宽度。
     */
    fun of(context: Context, manager: AppWidgetManager, id: Int, widthDp: Float, heightDp: Float): Float {
        if (context.resources.configuration.smallestScreenWidthDp < 600) return 1f
        val info = runCatching { manager.getAppWidgetInfo(id) }.getOrNull()
        val cellsH = info?.targetCellHeight?.takeIf { it > 0 } ?: 2
        val minWidthDp = info?.minWidth?.takeIf { it > 0 }?.let { it / context.resources.displayMetrics.density } ?: 110f
        return ratio(widthDp, heightDp, cellsH, minWidthDp)
    }

    internal fun ratio(widthDp: Float, heightDp: Float, cellsH: Int, minWidthDp: Float): Float {
        if (widthDp <= 0f || heightDp <= 0f) return 1f
        return minOf(heightDp / (cellsH * CELL_DP), widthDp / minWidthDp).coerceIn(1f, MAX)
    }

    /**
     * 把 `getAppWidgetOptions` 里的尺寸换成 dp。有的桌面按 1/256 dp 存（110dp 给成 28160），
     * 小组件不可能宽过几千 dp，超过就按 1/256 换算。
     */
    internal fun optionDp(raw: Int): Int = when {
        raw <= 0 -> 0
        raw > 4000 -> raw / 256
        else -> raw
    }

    /** 一个带 id 的控件在布局里的原始尺寸（px），0 / null 表示没设。 */
    internal class Spec(
        val id: Int,
        val textPx: Float,
        val maxWidth: Int,
        val padding: IntArray?,
        val margins: List<Pair<Int, Int>>,
        val width: Int,
        val height: Int,
    ) {
        val sized get() = textPx > 0f || maxWidth > 0 || padding != null || margins.isNotEmpty() || width > 0 || height > 0
    }

    private val specs = ConcurrentHashMap<Triple<Int, Float, Float>, List<Spec>>()

    /**
     * 按 [scale] 改写 [views]（由 [layout] 建的）里带 id 控件的尺寸。比例为 1 也照写一遍：
     * 桌面对同一布局是在旧视图上 reapply，不会退回 XML 的默认值，缩小后要靠这里写回原尺寸。
     */
    fun apply(context: Context, views: RemoteViews, @LayoutRes layout: Int, scale: Float) {
        // 手机上比例恒为 1、从没放大过，不必写回。HyperOS 的 Flutter 桌面吃不下这批改尺寸的动作：
        // 列表行画不出来，卡片其余部分停在旧画面，删掉重放才恢复（#894 之后手机上日程卡片空白）
        if (context.resources.configuration.smallestScreenWidthDp < 600) return
        fun px(v: Int) = (v * scale).roundToInt()
        for (s in specsOf(context, layout)) {
            if (s.textPx > 0f) views.setTextViewTextSize(s.id, TypedValue.COMPLEX_UNIT_PX, s.textPx * scale)
            if (s.maxWidth > 0) views.setInt(s.id, "setMaxWidth", px(s.maxWidth))
            s.padding?.let { views.setViewPadding(s.id, px(it[0]), px(it[1]), px(it[2]), px(it[3])) }
            for ((type, value) in s.margins) views.setViewLayoutMargin(s.id, type, value * scale, TypedValue.COMPLEX_UNIT_PX)
            if (s.width > 0) views.setViewLayoutWidth(s.id, s.width * scale, TypedValue.COMPLEX_UNIT_PX)
            if (s.height > 0) views.setViewLayoutHeight(s.id, s.height * scale, TypedValue.COMPLEX_UNIT_PX)
        }
    }

    /** 列表型小组件最多排几行；行号还用来区分点击的请求码，见 RequestCodes。 */
    const val MAX_ROWS = 10

    /**
     * 列表型小组件放得下几行：把未放大的 [layout] 按「实际尺寸 ÷ [scale]」排一遍，
     * [listId] 分到的高度除以一行的高度。尺寸未知时给 4 行。
     */
    fun rows(context: Context, @LayoutRes layout: Int, listId: Int, widthDp: Float, heightDp: Float, scale: Float): Int {
        if (widthDp <= 0f || heightDp <= 0f) return 4
        val density = context.resources.displayMetrics.density
        val root = inflate(context, layout)
        root.measure(
            View.MeasureSpec.makeMeasureSpec((widthDp / scale * density).roundToInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp / scale * density).roundToInt(), View.MeasureSpec.EXACTLY),
        )
        val available = root.findViewById<View>(listId)?.measuredHeight ?: 0
        return (available / context.resources.getDimensionPixelSize(R.dimen.widget_list_row_height)).coerceIn(1, MAX_ROWS)
    }

    internal fun specsOf(context: Context, @LayoutRes layout: Int): List<Spec> =
        specs.getOrPut(Triple(layout, context.resources.configuration.fontScale, context.resources.displayMetrics.density)) {
            buildList { collect(inflate(context, layout), this) }.filter { it.id != View.NO_ID && it.sized }
        }

    internal fun inflate(context: Context, @LayoutRes layout: Int): View =
        LayoutInflater.from(context).inflate(layout, FrameLayout(context), false)

    /** 不带 id 的也收，好让测试找出漏了 id 的控件。 */
    internal fun collect(view: View, out: MutableList<Spec>) {
        out += specOf(view)
        if (view is ViewGroup && view !is AdapterView<*>) {
            for (i in 0 until view.childCount) collect(view.getChildAt(i), out)
        }
    }

    private fun specOf(v: View): Spec {
        val lp = v.layoutParams
        val margins = (lp as? ViewGroup.MarginLayoutParams)?.let {
            listOf(
                RemoteViews.MARGIN_START to it.marginStart,
                RemoteViews.MARGIN_TOP to it.topMargin,
                RemoteViews.MARGIN_END to it.marginEnd,
                RemoteViews.MARGIN_BOTTOM to it.bottomMargin,
            ).filter { (_, value) -> value > 0 }
        }.orEmpty()
        val padding = intArrayOf(v.paddingLeft, v.paddingTop, v.paddingRight, v.paddingBottom).takeIf { p -> p.any { it > 0 } }
        val text = v as? TextView
        return Spec(
            id = v.id,
            textPx = text?.textSize ?: 0f,
            maxWidth = text?.maxWidth?.takeIf { it in 1 until Int.MAX_VALUE } ?: 0,
            padding = padding,
            margins = margins,
            width = lp?.width?.takeIf { it > 0 } ?: 0,
            height = lp?.height?.takeIf { it > 0 } ?: 0,
        )
    }
}
