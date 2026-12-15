package com.xjtu.toolbox.ui.glass.coui

import android.os.SystemClock
import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireView
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.ceil
import org.json.JSONObject

/**
 * 每个源只挂到一个内容节点, 该子树不得采样自身。parent 用于叠加所属窗口。
 *
 * [sampleOnly]：源节点只录进采样层、不画上屏。给玻璃垫一条采样底色时用（顶栏外的分类胶囊、
 * 列表里的搜索头）：这条底色和后面的页面同色，画上屏毫无用处，反而会把上方兄弟节点伸进来的
 * 投影整块盖掉，在它上沿切出一条硬线。少画一遍，录制照旧。
 */
@Composable
fun rememberCouiBackdrop(
    parent: CouiBackdrop? = null,
    diagnosticName: String? = null,
    sampleOnly: Boolean = false,
    drawSource: ContentDrawScope.() -> Unit = { drawContent() },
): CouiBackdrop {
    var diagnosticGeneration by remember { mutableIntStateOf(0) }
    val layer = key(diagnosticGeneration) { rememberGraphicsLayer() }
    val snapshotLayer = key(diagnosticGeneration) { rememberGraphicsLayer() }
    val source = rememberUpdatedState(drawSource)
    return remember(layer, snapshotLayer, parent, diagnosticName, sampleOnly) {
        CouiBackdrop(layer, snapshotLayer, parent, diagnosticName, { diagnosticGeneration++ }, sampleOnly) { source.value(this) }
    }
}

fun Modifier.couiBackdrop(backdrop: CouiBackdrop): Modifier = then(BackdropElement(backdrop))

/** 共享降采样快照的缩放比例：玻璃消费方自带模糊，0.5x 面积仅 1/4，多玻璃共享同一份 FBO 纹理。 */
private const val SharedSnapshotScale = 0.5f

/** 只持有源图层和坐标, 不持有效果、组件动画或输入状态。 */
class CouiBackdrop internal constructor(
    private val layer: GraphicsLayer,
    private val snapshotLayer: GraphicsLayer,
    private val parent: CouiBackdrop?,
    internal val diagnosticName: String?,
    private val recreateForDiagnostics: () -> Unit,
    private val sampleOnly: Boolean,
    private val drawSource: ContentDrawScope.() -> Unit,
) {
    private var drawPassCount = 0L
    private var recordCallbackCount = 0L
    private var sampleCount = 0L
    private var lastRecordMs = 0L
    // 主内容默认不离屏（Auto）：正文直接全分辨率画上屏。
    // 当同一份源有 >= 2 个玻璃消费者时，自动通过 0.5x 的离屏 snapshotLayer 共享单次栅格化结果，
    // 避免整页 DisplayList 在 RenderThread 上被各处玻璃重复重放 N 遍。
    // 顶栏表面 / 菜单层等小区域或隔离层可置 isolate = true，直接 1.0x 单次离屏共享。
    private var isolate = false
    /** 即使只有 1 个消费者也走 0.5x 离屏共享快照（用于包住整个导航树或静态壁纸的根采样源）。 */
    private var sharedSnapshot = false
    private var activeConsumers = 0
    private var sourceInvalidator: (() -> Unit)? = null
    private var preDrawEnabler: (() -> Unit)? = null
    private var snapshotSize = IntSize.Zero
    private var snapshotDensity: Density? = null
    private var snapshotLayoutDirection: LayoutDirection? = null
    private var snapshotRecorded = false
    private val redrawSignal = mutableStateOf(Unit, neverEqualPolicy())
    // 自上次通知以来有没有跨窗口的采样者读过信号。没人读时不写：每次写都会让 Recomposer 再排一帧空帧
    private var crossWindowReader = false
    private val sourceToTarget = Matrix()
    // 首次采样可能先于源绘制, 就绪状态必须唤醒已等待的消费者。
    private var recorded by mutableStateOf(false)
    internal var coordinates: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())

    init {
        layer.compositingStrategy = CompositingStrategy.Auto
        layer.clip = true
        snapshotLayer.compositingStrategy = CompositingStrategy.Offscreen
        snapshotLayer.clip = true
    }

    internal fun setIsolated(isolated: Boolean) {
        isolate = isolated
        updateCompositingStrategy()
    }

    /** 开启后即使仅 1 个消费者也通过 0.5x 离屏快照采样，避免转场/拖动时反复重放重型子树。 */
    fun setSharedSnapshot(enabled: Boolean) {
        sharedSnapshot = enabled
    }

    /** 材质组合在退出动画期间仍须存在, 源及父链随该组合成对保留和释放。 */
    @Composable
    internal fun RetainWhileComposed() {
        DisposableEffect(this) {
            retain()
            onDispose { release() }
        }
    }

    internal fun retain() {
        val wasIdle = activeConsumers == 0
        activeConsumers++
        parent?.retain()
        // 从无消费者切到有消费者：若此前因无人采样跳过了录制，立刻通知源节点补录一帧
        if (wasIdle && !recorded) sourceInvalidator?.invoke()
    }

    internal fun release() {
        check(activeConsumers > 0) { "背景源消费者必须成对释放" }
        activeConsumers--
        parent?.release()
    }

    internal fun attachHost(invalidator: () -> Unit, enablePreDraw: () -> Unit) {
        sourceInvalidator = invalidator
        preDrawEnabler = enablePreDraw
        if (activeConsumers > 0 && !recorded) invalidator()
        if (crossWindowReader) enablePreDraw()
    }

    internal fun detachHost() {
        sourceInvalidator = null
        preDrawEnabler = null
    }

    private fun updateCompositingStrategy() {
        if (layer.isReleased) return
        layer.compositingStrategy = if (isolate) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }

    /**
     * 顶替本层被采样的那些源。本层包住的东西比采样者要的多时用：底栏的源包着所有页面和它们的顶栏，
     * 而顶栏的模糊、每颗顶栏按钮又各自引用了一遍页面——渲染线程每帧同步时，采样者每引用本层一次，
     * 就把这些嵌套的引用全部重走一遍。底栏要的只是页面正文，让可见页面把正文层登记进来顶替。
     * 读它的地方在绘制阶段，增减会让采样者自己重画。
     */
    private val substitutes = androidx.compose.runtime.mutableStateListOf<CouiBackdrop>()

    /** 登记一个顶替源；它随登记被留住（没有别的采样者时也照常录制）。 */
    internal fun addSubstitute(source: CouiBackdrop) {
        if (source === this || source in substitutes) return
        source.retain()
        substitutes.add(source)
    }

    /** 顶替源只录了正文，外层铺的页面底色不在里面：采顶替源前先补这层底色。 */
    internal var substituteBase = Color.Transparent

    /** 本层自己的底色：采样时先铺它再画父源和本层（见 `CouiPageBackdrop.setBase`）。 */
    internal var base = Color.Transparent

    internal fun removeSubstitute(source: CouiBackdrop) {
        if (substitutes.remove(source)) source.release()
    }

    /** 目标 DrawScope 原点须对应 target; 扩展采样区由调用方平移。 */
    fun draw(scope: DrawScope, target: LayoutCoordinates) {
        if (CouiRenderDiagnostics.enabled) sampleCount++
        if (substitutes.isNotEmpty()) {
            // 无壁纸时正文是透明的，不补底色的话底栏材质补丁（Src 回填）会把整块采样区刷成黑色（#878）
            // 铺满当前裁剪区：补丁按自身位置平移画布，按 scope 尺寸画的矩形盖不到右端的附件
            if (substituteBase.alpha > 0f) scope.drawContext.canvas.nativeCanvas.drawColor(substituteBase.toArgb())
            for (i in substitutes.indices) substitutes[i].draw(scope, target)
            return
        }
        if (base.alpha > 0f) scope.drawContext.canvas.nativeCanvas.drawColor(base.toArgb())
        parent?.draw(scope, target)
        val source = coordinates ?: return
        if (!recorded || !source.isAttached || !target.isAttached) return
        // 同窗口沿用 RenderNode 依赖更新; 仅跨窗口懒开启 PreDraw 监听, 避免平时持续空转。
        if (source.findRootCoordinates() !== target.findRootCoordinates()) {
            crossWindowReader = true
            preDrawEnabler?.invoke()
            redrawSignal.value
        }
        val width = source.size.width.toFloat()
        val height = source.size.height.toFloat()
        if (width <= 0f || height <= 0f) return
        val origin = target.screenToLocal(source.localToScreen(Offset.Zero))
        val right = target.screenToLocal(source.localToScreen(Offset(width, 0f)))
        val bottom = target.screenToLocal(source.localToScreen(Offset(0f, height)))
        if (!origin.isFinite || !right.isFinite || !bottom.isFinite) return
        // 仅对显式开启 sharedSnapshot 的静态根源（如全局壁纸）贴 0.5x 离屏快照：
        // 滚动页面若整屏离屏，会破坏 HWUI 裁剪剔除，导致每滚动 1px 都在 Sync 阶段整屏重绘。
        val useSnapshot = !isolate && sharedSnapshot && snapshotRecorded && !snapshotLayer.isReleased
        val drawTargetLayer = if (useSnapshot) snapshotLayer else layer
        val invScale = if (useSnapshot) 1f / SharedSnapshotScale else 1f
        val xAxis = (right - origin) * (invScale / width)
        val yAxis = (bottom - origin) * (invScale / height)
        // shortcut: 仅支持二维仿射; 组件引入三维翻转时需使用完整投影矩阵。
        sourceToTarget[0, 0] = xAxis.x
        sourceToTarget[0, 1] = xAxis.y
        sourceToTarget[1, 0] = yAxis.x
        sourceToTarget[1, 1] = yAxis.y
        sourceToTarget[3, 0] = origin.x
        sourceToTarget[3, 1] = origin.y
        scope.withTransform({ transform(sourceToTarget) }) { drawLayer(drawTargetLayer) }
    }

    /** 仅在几何/密度变化时在源节点绘制后录制一次 0.5x 快照引用指令；内容滚动由 HWUI RenderNode 依赖自动单次更新。 */
    private fun ensureSharedSnapshot(density: Density, layoutDirection: LayoutDirection, sourceSize: IntSize) {
        if (snapshotLayer.isReleased || sourceSize.width <= 0 || sourceSize.height <= 0) return
        val halfSize = IntSize(
            ceil(sourceSize.width * SharedSnapshotScale).toInt().coerceAtLeast(1),
            ceil(sourceSize.height * SharedSnapshotScale).toInt().coerceAtLeast(1),
        )
        if (snapshotRecorded && snapshotSize == halfSize && snapshotDensity == density && snapshotLayoutDirection == layoutDirection) {
            return
        }
        snapshotLayer.record(density, layoutDirection, halfSize) {
            scale(SharedSnapshotScale, SharedSnapshotScale, Offset.Zero) {
                drawLayer(layer)
            }
        }
        snapshotSize = halfSize
        snapshotDensity = density
        snapshotLayoutDirection = layoutDirection
        snapshotRecorded = true
    }

    internal fun recordAndDraw(scope: ContentDrawScope) {
        if (CouiRenderDiagnostics.enabled) drawPassCount++
        // 无任何玻璃消费者时直接透传绘制，跳过离屏/图层录制（如首页无悬浮球时的 AppRoot 源）
        if (activeConsumers == 0 && !CouiRenderDiagnostics.enabled) {
            recorded = false
            snapshotRecorded = false
            if (!sampleOnly) drawSource(scope)
            return
        }
        scope.apply {
            // 使用 DrawScope 的 record 重定向 Canvas, 补底和 drawContent 共用同一份录制。
            layer.record {
                if (CouiRenderDiagnostics.enabled) {
                    recordCallbackCount++
                    lastRecordMs = SystemClock.uptimeMillis()
                }
                drawSource(this@apply)
            }
            if (!sampleOnly) drawLayer(layer)
        }
        if (!isolate && sharedSnapshot) {
            val size = IntSize(ceil(scope.size.width).toInt(), ceil(scope.size.height).toInt())
            ensureSharedSnapshot(Density(scope.density, scope.fontScale), scope.layoutDirection, size)
        }
        recorded = true
        invalidate()
    }

    /** 通知跨窗口的采样者重画；它重画时读信号会重新登记，同窗口的靠 RenderNode 依赖自动更新。 */
    internal fun invalidate() {
        if (!crossWindowReader) return
        crossWindowReader = false
        redrawSignal.value = Unit
    }

    internal fun detach() {
        coordinates = null
        recorded = false
        invalidate()
    }

    internal fun diagnosticState(): JSONObject = JSONObject()
        .put("name", diagnosticName ?: "unnamed")
        .put("layerId", layer.layerId)
        .put("ownerViewId", layer.ownerViewId)
        .put("parentLayerId", parent?.layer?.layerId ?: JSONObject.NULL)
        .put("recorded", recorded)
        .put("released", layer.isReleased)
        .put("width", layer.size.width)
        .put("height", layer.size.height)
        .put("alpha", layer.alpha.toDouble())
        .put("clip", layer.clip)
        .put("outline", layer.outline.toString())
        .put("scaleX", layer.scaleX.toDouble())
        .put("scaleY", layer.scaleY.toDouble())
        .put("translationX", layer.translationX.toDouble())
        .put("translationY", layer.translationY.toDouble())
        .put("blendMode", layer.blendMode.toString())
        .put("compositingStrategy", layer.compositingStrategy.toString())
        .put("isolated", isolate)
        .put("activeConsumers", activeConsumers)
        .put("drawPassCount", drawPassCount)
        .put("recordCallbackCount", recordCallbackCount)
        .put("sampleCount", sampleCount)
        .put("lastRecordMs", lastRecordMs)
        .put("coordinates", diagnosticCoordinates(coordinates))

    internal suspend fun diagnosticCapture(): ImageBitmap {
        check(recorded && !layer.isReleased) { "采样层尚未就绪或已释放: $diagnosticName" }
        return layer.toImageBitmap().also {
            check(recorded && !layer.isReleased) { "采样层在导出期间失效: $diagnosticName" }
        }
    }

    internal fun diagnosticRecreate() {
        recreateForDiagnostics()
    }
}

private data class BackdropElement(val backdrop: CouiBackdrop) : ModifierNodeElement<BackdropNode>() {
    override fun create() = BackdropNode(backdrop)

    override fun update(node: BackdropNode) {
        if (node.backdrop === backdrop) return
        val coordinates = node.backdrop.coordinates
        CouiRenderDiagnostics.detachSource(node.backdrop)
        node.backdrop.detachHost()
        node.backdrop.detach()
        node.backdrop = backdrop
        backdrop.coordinates = coordinates
        if (node.isAttached) {
            node.bindHost()
            CouiRenderDiagnostics.attachSource(backdrop) { node.invalidateDraw() }
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "couiBackdrop"
    }
}

private class BackdropNode(var backdrop: CouiBackdrop) : Modifier.Node(), DrawModifierNode,
    GlobalPositionAwareModifierNode, ViewTreeObserver.OnPreDrawListener, ViewTreeObserver.OnWindowFocusChangeListener {
    private var observer: ViewTreeObserver? = null
    private var preDrawListening = false

    fun bindHost() {
        backdrop.attachHost(
            invalidator = { if (isAttached) invalidateDraw() },
            enablePreDraw = {
                if (isAttached && !preDrawListening) {
                    val vto = observer?.takeIf { it.isAlive } ?: requireView().viewTreeObserver.also { observer = it }
                    vto.addOnPreDrawListener(this)
                    preDrawListening = true
                }
            },
        )
    }

    override fun onAttach() {
        // 仅在出现跨窗口采样者（菜单/弹窗）时才懒注册 OnPreDrawListener，平时零帧监听开销。
        bindHost()
        if (CouiRenderDiagnostics.enabled) {
            observer = requireView().viewTreeObserver.also { it.addOnWindowFocusChangeListener(this) }
            CouiRenderDiagnostics.attachSource(backdrop) { invalidateDraw() }
        }
    }

    override fun onDetach() {
        val current = observer?.takeIf { it.isAlive } ?: runCatching { requireView().viewTreeObserver }.getOrNull()
        if (preDrawListening) {
            current?.removeOnPreDrawListener(this)
            preDrawListening = false
        }
        current?.removeOnWindowFocusChangeListener(this)
        CouiRenderDiagnostics.detachSource(backdrop)
        observer = null
        backdrop.detachHost()
        backdrop.detach()
    }

    override fun onPreDraw(): Boolean {
        backdrop.invalidate()
        return true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        CouiRenderDiagnostics.event("window.focus source=${backdrop.diagnosticName} focused=$hasFocus")
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        backdrop.coordinates = coordinates
    }

    override fun ContentDrawScope.draw() = backdrop.recordAndDraw(this)
}
