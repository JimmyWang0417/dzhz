package com.xjtu.toolbox.jiaocai1

import io.github.dzhz.ui.overlay.DialogButtons
import com.xjtu.toolbox.jiaocai.l10n.JiaocaiStrings
import com.xjtu.toolbox.jiaocai.l10n.JiaocaiStringsTable
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.overlay.RoundDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import io.github.dzhz.ui.fields.TextField

internal enum class TextbookPenTool {
    Ink,
    Highlight,
    Note,
    Erase,
}

internal fun TextbookPenTool.localizedLabel(strings: JiaocaiStringsTable): String = when (this) {
    TextbookPenTool.Ink -> strings.penToolInk
    TextbookPenTool.Highlight -> strings.penToolHighlight
    TextbookPenTool.Note -> strings.penToolNote
    TextbookPenTool.Erase -> strings.penToolErase
}

private data class NoteEditor(val point: Offset, val existing: Jiaocai1Annotation?)

internal class TextbookPenControls(
    val palette: Jiaocai1PenPalette?,
    private val store: Jiaocai1AnnotationStore?,
    private val scope: CoroutineScope,
) {
    var tool by mutableStateOf<TextbookPenTool?>(null)
    var ink by mutableStateOf(palette?.ink?.first())
    var highlighter by mutableStateOf(palette?.highlighter?.first())
    var inkWidth by mutableStateOf(palette?.inkWidths?.defaultPercent?.toFloat())
    var highlighterWidth by mutableStateOf(palette?.highlighterWidths?.defaultPercent?.toFloat())
    private val pages = mutableMapOf<String, TextbookAnnotationEditor>()
    var activePage by mutableStateOf<Pair<String, String>?>(null)
        private set

    fun editorFor(page: String): TextbookAnnotationEditor =
        pages.getOrPut(page) { TextbookAnnotationEditor(checkNotNull(store), page, scope) }

    fun selectPage(page: String, label: String) {
        activePage = page to label
    }

    val activeEditor: TextbookAnnotationEditor?
        get() = activePage?.let { pages[it.first] }

    fun widthsFor(tool: TextbookPenTool?): Jiaocai1PenWidthRange? = when (tool) {
        TextbookPenTool.Ink -> palette?.inkWidths
        TextbookPenTool.Highlight -> palette?.highlighterWidths
        else -> null
    }

    fun widthFor(tool: TextbookPenTool?): Float? = when (tool) {
        TextbookPenTool.Ink -> inkWidth
        TextbookPenTool.Highlight -> highlighterWidth
        else -> null
    }
}

internal class TextbookAnnotationEditor(
    private val store: Jiaocai1AnnotationStore,
    private val page: String,
    private val scope: CoroutineScope,
) {
    var marks by mutableStateOf<List<Jiaocai1Annotation>?>(null)
        private set
    var errorText by mutableStateOf<UiText?>(null)
        private set
    val error: String? get() = errorText?.resolve()
    private val undo = mutableStateListOf<List<Jiaocai1Annotation>>()
    private val redo = mutableStateListOf<List<Jiaocai1Annotation>>()
    private val pending = ArrayDeque<List<Jiaocai1Annotation>>()
    private var writing = false
    private var loading = false

    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    fun load() {
        if (marks != null || loading || writing) return
        loading = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                marks = store.load(page)
                errorText = null
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                errorText = UiText.dynamic { JiaocaiStrings.of(it).annotationLoadFailed }
            } finally {
                loading = false
            }
        }
    }

    fun add(entry: Jiaocai1Annotation) {
        val current = marks ?: return
        if (current.size >= JIAOCAI_MAX_ANNOTATIONS) {
            errorText = UiText.dynamic { JiaocaiStrings.of(it).annotationLimitReached }
            return
        }
        edit(current + entry.copy(
            points = entry.points.map { Offset(it.x.annotationPrecision(), it.y.annotationPrecision()) },
            pressures = entry.pressures.map { it.annotationPrecision() },
        ))
    }

    fun edit(next: List<Jiaocai1Annotation>) {
        val current = marks ?: return
        if (next == current) return
        if (undo.size == 32) undo.removeAt(0)
        undo.add(current)
        redo.clear()
        save(next)
    }

    fun undo() {
        val current = marks ?: return
        if (!canUndo) return
        redo.add(current)
        save(undo.removeAt(undo.lastIndex))
    }

    fun redo() {
        val current = marks ?: return
        if (!canRedo) return
        undo.add(current)
        save(redo.removeAt(redo.lastIndex))
    }

    private fun save(next: List<Jiaocai1Annotation>) {
        val previous = marks.orEmpty()
        marks = next
        errorText = null
        pending.addLast(next)
        if (writing) return
        writing = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                var saved = previous
                try {
                    while (pending.isNotEmpty()) {
                        val snapshot = pending.removeFirst()
                        val expected = saved
                        saved = store.update(page) { current ->
                            check(current == expected) { "Annotations changed in another reader" }
                            snapshot
                        }
                    }
                } catch (_: Exception) {
                    pending.clear()
                    marks = null
                    marks = runCatching { store.load(page) }.getOrDefault(saved)
                    undo.clear()
                    redo.clear()
                    errorText = UiText.dynamic { JiaocaiStrings.of(it).annotationSaveFailed }
                } finally {
                    writing = false
                }
            }
        }
    }
}

private fun Float.annotationPrecision(): Float =
    (this * JIAOCAI_ANNOTATION_UNITS).roundToInt().toFloat() / JIAOCAI_ANNOTATION_UNITS

@Composable
internal fun AnnotatedTextbookPage(
    bitmap: ImageBitmap,
    label: String,
    pageId: String,
    controls: TextbookPenControls,
) {
    val editor = remember(controls, pageId) { controls.editorFor(pageId) }
    var noteEditor by remember(editor) { mutableStateOf<NoteEditor?>(null) }
    val draft = remember(editor) { TextbookStrokeDraft() }
    val predictor = rememberTextbookStrokePredictor()
    var pageCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    LaunchedEffect(editor) { editor.load() }
    if (predictor != null) {
        LaunchedEffect(draft) {
            snapshotFlow { draft.prediction }.collectLatest { prediction ->
                if (prediction != null) {
                    delay(32)
                    if (draft.prediction === prediction) draft.prediction = null
                }
            }
        }
    }

    val acceptPen by rememberUpdatedState(editor.marks != null && noteEditor == null)
    val finishPen by rememberUpdatedState<(TextbookStrokeDraft) -> Unit> { stroke ->
        val points = stroke.points.toList()
        val end = points.last()
        val marks = editor.marks.orEmpty()
        when (stroke.activeTool) {
            TextbookPenTool.Ink -> editor.add(Jiaocai1Annotation(
                Jiaocai1AnnotationKind.Ink, points, argb = stroke.argb,
                pressures = if (controls.palette != null) stroke.pressures.toList() else emptyList(),
                strokeWidthPercent = stroke.strokeWidthPercent,
            ))
            TextbookPenTool.Highlight -> editor.add(
                if (controls.palette != null) {
                    Jiaocai1Annotation(
                        Jiaocai1AnnotationKind.Highlighter, points, argb = stroke.argb, strokeWidthPercent = stroke.strokeWidthPercent,
                    )
                } else {
                    Jiaocai1Annotation(Jiaocai1AnnotationKind.Highlight, listOf(points.first(), end))
                },
            )
            TextbookPenTool.Note -> if ((end - points.first()).getDistance() < 0.025f) {
                val target = marks.lastOrNull {
                    it.kind == Jiaocai1AnnotationKind.Note && (it.points.first() - end).getDistance() < 0.025f
                }
                noteEditor = NoteEditor(target?.points?.first() ?: end, target)
            }
            TextbookPenTool.Erase -> {
                val targets = if (controls.palette != null) stroke.erased.keys else
                    listOfNotNull(legacyEraseTarget(marks, points.first(), end))
                editor.edit(marks.filterNot { it.id in targets })
            }
            null -> Unit
        }
    }

    TextbookAnnotationCanvas(
        bitmap = bitmap,
        label = label,
        marks = editor.marks.orEmpty(),
        draft = draft,
        freehandHighlight = controls.palette != null,
        error = editor.error,
        pen = Modifier.onGloballyPositioned { pageCoordinates = it }.textbookPenInput(
            draft, controls, predictor, { pageCoordinates }, { acceptPen }, { editor.marks.orEmpty() },
            startPen = { controls.selectPage(pageId, label) },
            finishPen = { finishPen(it) },
        ),
    )

    noteEditor?.let { target ->
        TextbookNoteEditor(target, onDismiss = { noteEditor = null }) { note ->
            when (val existing = target.existing) {
                null -> editor.add(Jiaocai1Annotation(Jiaocai1AnnotationKind.Note, listOf(target.point), note))
                else -> editor.edit(editor.marks.orEmpty().map { if (it.id == existing.id) it.copy(text = note) else it })
            }
            noteEditor = null
        }
    }
}

@Composable
private fun TextbookAnnotationCanvas(
    bitmap: ImageBitmap,
    label: String,
    marks: List<Jiaocai1Annotation>,
    draft: TextbookStrokeDraft,
    freehandHighlight: Boolean,
    error: String?,
    pen: Modifier,
) {
    val strokes = remember { TextbookStrokeCache() }
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val frame = fitTextbookPage(
            IntSize(constraints.maxWidth, constraints.maxHeight),
            IntSize(bitmap.width, bitmap.height),
        )
        if (frame.width > 0 && frame.height > 0) {
            val density = LocalDensity.current
            Box(
                Modifier.size(with(density) { frame.width.toDp() }, with(density) { frame.height.toDp() })
                    .clipToBounds()
                    .then(pen),
            ) {
                Image(bitmap, label, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds)
                Canvas(Modifier.matchParentSize()) {
                    strokes.retain(size, marks.map { it.id })
                    marks.forEach { mark ->
                        if (mark.id !in draft.erased) {
                            drawAnnotation(mark.kind, mark.points, mark.argb, mark.pressures, mark.strokeWidthPercent) { width, build ->
                                strokes.path(mark.id, mark.points, mark.pressures, width, build)
                            }
                        }
                    }
                    val preview = when (draft.activeTool) {
                        TextbookPenTool.Ink -> Jiaocai1AnnotationKind.Ink
                        TextbookPenTool.Highlight -> if (freehandHighlight) Jiaocai1AnnotationKind.Highlighter else Jiaocai1AnnotationKind.Highlight
                        else -> null
                    }
                    if (preview != null && draft.points.isNotEmpty()) {
                        val prediction = draft.prediction?.point
                        val points = if (prediction == null) draft.points else draft.points + prediction
                        val pressures = when {
                            !freehandHighlight -> emptyList()
                            prediction == null -> draft.pressures
                            else -> draft.pressures + draft.pressures.last()
                        }
                        drawAnnotation(
                            preview, points, draft.argb, pressures, draft.strokeWidthPercent,
                        )
                    }
                }
            }
        }
        error?.let {
            Text(it, color = DzhzTheme.colors.danger, modifier = Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun TextbookNoteEditor(target: NoteEditor, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val strings = JiaocaiStrings.current
    val common = CommonStrings.current
    var note by remember(target) { mutableStateOf(target.existing?.text.orEmpty()) }
    RoundDialog(show = true, title = strings.penToolNote, onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextField(note, { note = it.take(JIAOCAI_MAX_NOTE_LENGTH) }, label = strings.noteContentLabel,
                maxLines = 5, modifier = Modifier.fillMaxWidth())
            DialogButtons(common.save, { onSave(note.trim()) }, cancel = common.cancel, onCancel = onDismiss, enabled = note.isNotBlank())
        }
    }
}

// 每次预测都有独立的生命周期，即使页面裁剪后坐标与上一帧相同。
private class TextbookStrokePreview(val point: Offset)

private class TextbookStrokeDraft {
    val points = mutableStateListOf<Offset>()
    val pressures = mutableStateListOf<Float>()
    val erased = mutableStateMapOf<String, Unit>()
    // 预测只参与这一帧的预览。保存和擦除始终使用真实采样点。
    var prediction by mutableStateOf<TextbookStrokePreview?>(null)
    var activeTool by mutableStateOf<TextbookPenTool?>(null)
        private set
    var argb: Int? = null
        private set
    var strokeWidthPercent: Float? = null
        private set

    private var eraseCandidates = emptyList<Pair<Jiaocai1Annotation, Rect>>()

    fun begin(tool: TextbookPenTool, color: Int?, widthPercent: Float?, erasing: List<Jiaocai1Annotation>) {
        eraseCandidates = erasing.map { mark ->
            mark to Rect(
                left = mark.points.minOf { it.x }, top = mark.points.minOf { it.y },
                right = mark.points.maxOf { it.x }, bottom = mark.points.maxOf { it.y },
            )
        }
        argb = color
        strokeWidthPercent = widthPercent
        activeTool = tool
    }

    fun add(point: Offset, pressure: Float, frame: IntSize) {
        val previous = points.lastOrNull()
        if (eraseCandidates.isNotEmpty()) {
            val start = previous ?: point
            val scale = Size(frame.width.toFloat(), frame.height.toFloat())
            val distance = renderedPagePoint(point - start, scale).getDistance()
            val steps = ceil(distance / (scale.minDimension * 0.009f)).toInt().coerceAtLeast(1)
            eraseCandidates.forEach { (mark, bounds) ->
                val radius = mark.hitRadius(scale)
                if (mark.id !in erased && sweepOverlapsBounds(start, point, bounds, scale, radius) &&
                    (0..steps).any { mark.isNear(start + (point - start) * (it.toFloat() / steps), scale, radius) }
                ) {
                    erased[mark.id] = Unit
                }
            }
        }
        if (previous != null && (point - previous).getDistanceSquared() <= 0.00000025f) return
        if (points.size == JIAOCAI_MAX_STROKE_POINTS) {
            for (index in points.lastIndex downTo 1) {
                if (index % 2 == 0) continue
                points.removeAt(index)
                pressures.removeAt(index)
            }
        }
        points.add(point)
        pressures.add(pressure.takeIf { it.isFinite() && it > 0f }?.coerceAtMost(1f) ?: 0.5f)
    }

    fun clear() {
        prediction = null
        activeTool = null
        points.clear()
        pressures.clear()
        erased.clear()
        eraseCandidates = emptyList()
    }
}

private fun Modifier.textbookPenInput(
    draft: TextbookStrokeDraft,
    controls: TextbookPenControls,
    predictor: TextbookStrokePredictor?,
    coordinates: () -> LayoutCoordinates?,
    acceptPen: () -> Boolean,
    marks: () -> List<Jiaocai1Annotation>,
    startPen: () -> Unit,
    finishPen: (TextbookStrokeDraft) -> Unit,
): Modifier = pointerInput(draft, controls, controls.tool, predictor) {
    val penMode = controls.tool ?: return@pointerInput
    // 一笔结束就重新等笔尖按下。手掌或另一根手指可能一直没离开屏幕。
    awaitPointerEventScope {
        var pen: PointerId? = null
        try {
            while (true) {
                val event = awaitPointerEvent()
                val activePen = pen
                val change = when {
                    activePen != null -> event.changes.firstOrNull { it.id == activePen }
                    acceptPen() -> event.changes.firstOrNull { it.startsTextbookStroke(size) }
                    else -> null
                }
                if (change != null) {
                    if (activePen != null && !change.pressed && event.isTextbookStrokeCancelled(change)) {
                        draft.clear()
                        predictor?.reset()
                        pen = null
                        continue
                    }
                    if (activePen == null) {
                        pen = change.id
                        val tool = if (change.type == PointerType.Eraser) TextbookPenTool.Erase else penMode
                        val color = when (tool) {
                            TextbookPenTool.Ink -> controls.ink
                            TextbookPenTool.Highlight -> controls.highlighter
                            else -> null
                        }
                        val erasing = if (tool == TextbookPenTool.Erase && controls.palette != null) marks() else emptyList()
                        draft.begin(tool, color?.argb, controls.widthFor(tool), erasing)
                        startPen()
                    }
                    // The zoom container only receives unconsumed gestures.
                    event.changes.forEach { it.consume() }
                    change.historical.forEach {
                        draft.add(normalizedPagePoint(it.position, size), change.pressure, size)
                    }
                    val pressure = if (change.pressed) change.pressure else draft.pressures.lastOrNull() ?: 0.5f
                    draft.add(normalizedPagePoint(change.position, size), pressure, size)
                    if (!change.pressed) {
                        finishPen(draft)
                        draft.clear()
                        predictor?.reset()
                        pen = null
                    } else if (draft.activeTool == TextbookPenTool.Ink ||
                        (draft.activeTool == TextbookPenTool.Highlight && controls.palette != null)
                    ) {
                        draft.prediction = predictor?.predict(event, change, coordinates())?.let {
                            TextbookStrokePreview(normalizedPagePoint(it, size))
                        }
                    }
                }
            }
        } finally {
            predictor?.reset()
            draft.clear()
        }
    }
}

private fun PointerInputChange.startsTextbookStroke(size: IntSize): Boolean =
    (type == PointerType.Stylus || type == PointerType.Eraser) &&
        !isConsumed && changedToDownIgnoreConsumed() &&
        position.x in 0f..size.width.toFloat() && position.y in 0f..size.height.toFloat()

private fun DrawScope.drawAnnotation(
    kind: Jiaocai1AnnotationKind,
    points: List<Offset>,
    argb: Int?,
    pressures: List<Float>,
    strokeWidthPercent: Float?,
    /** 已落盘的笔迹传缓存进来；草稿每帧都在变，直接现建。 */
    cachedPath: (width: Float, build: () -> Path) -> Path = { _, build -> build() },
) {
    val start = renderedPagePoint(points.first(), size)
    if (kind == Jiaocai1AnnotationKind.Note) {
        val radius = (size.minDimension * 0.013f).coerceAtLeast(5.dp.toPx())
        drawCircle(Color.White, radius + 1.dp.toPx(), start)
        drawCircle(Color(0xFF265BD8), radius, start)
        drawCircle(Color.White, radius / 4, start)
        return
    }
    if (kind == Jiaocai1AnnotationKind.Highlight) {
        val end = renderedPagePoint(points.last(), size)
        val minimum = size.minDimension * 0.022f
        val width = kotlin.math.abs(end.x - start.x).coerceAtLeast(minimum)
        val height = kotlin.math.abs(end.y - start.y).coerceAtLeast(minimum)
        val center = (start + end) / 2f
        drawRect(Color(0x59FFC107), topLeft = center - Offset(width / 2f, height / 2f), size = Size(width, height))
        return
    }
    val highlighter = kind == Jiaocai1AnnotationKind.Highlighter
    val color = if (highlighter) Color(argb ?: 0xFFFFC107.toInt()).copy(alpha = 0.35f)
        else Color(argb ?: 0xFF1943B5.toInt())
    val width = size.minDimension * when {
        strokeWidthPercent != null -> kind.strokeWidthFraction(strokeWidthPercent)
        highlighter -> 0.022f
        else -> 0.0045f
    }
    if (points.size == 1) {
        drawCircle(color, fallbackDotRadius(width, kind, strokeWidthPercent, pressures.firstOrNull()), start)
        return
    }
    if (!usesSmoothCenterline(kind, points.size, pressures.size)) {
        val path = cachedPath(width) {
            pressureStrokeOutline(
                points.map { renderedPagePoint(it, size) },
                pressures.map { pressureHalfWidth(width, it) },
            )
        }
        drawPath(path, color)
    } else {
        val path = cachedPath(width) { smoothStrokePath(points.map { renderedPagePoint(it, size) }) }
        drawPath(path, color, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

internal fun fallbackDotRadius(
    width: Float,
    kind: Jiaocai1AnnotationKind,
    strokeWidthPercent: Float?,
    pressure: Float?,
): Float {
    if (kind == Jiaocai1AnnotationKind.Ink && strokeWidthPercent != null && pressure != null) {
        return pressureHalfWidth(width, pressure)
    }
    return width / 2f
}

/** 压感 0..1 映射到 0.55..1.65 倍笔宽，取一半作半径。 */
internal fun pressureHalfWidth(width: Float, pressure: Float): Float = width * (0.55f + pressure * 1.1f) / 2f

internal fun legacyEraseTarget(marks: List<Jiaocai1Annotation>, start: Offset, end: Offset): String? {
    if ((end - start).getDistance() >= 0.025f) return null
    return marks.lastOrNull { it.isNear(end, Size(1f, 1f), 0.025f) }?.id
}

internal fun sweepOverlapsBounds(start: Offset, end: Offset, bounds: Rect, size: Size, radius: Float): Boolean {
    val x = radius / size.width
    val y = radius / size.height
    return minOf(start.x, end.x) <= bounds.right + x && maxOf(start.x, end.x) >= bounds.left - x &&
        minOf(start.y, end.y) <= bounds.bottom + y && maxOf(start.y, end.y) >= bounds.top - y
}

private fun Jiaocai1Annotation.hitRadius(size: Size): Float {
    val base = when (kind) {
        Jiaocai1AnnotationKind.Highlighter, Jiaocai1AnnotationKind.Note -> 0.018f
        else -> 0.012f
    }
    val halfStroke = if (strokeWidthPercent != null) kind.strokeWidthFraction(strokeWidthPercent) / 2 else 0f
    return size.minDimension * maxOf(base, halfStroke)
}

internal fun Jiaocai1Annotation.isNear(pagePoint: Offset, size: Size, threshold: Float = hitRadius(size)): Boolean {
    val point = renderedPagePoint(pagePoint, size)
    if (kind == Jiaocai1AnnotationKind.Highlight) {
        val start = renderedPagePoint(points.first(), size)
        val end = renderedPagePoint(points.last(), size)
        return point.x in (minOf(start.x, end.x) - threshold)..(maxOf(start.x, end.x) + threshold) &&
            point.y in (minOf(start.y, end.y) - threshold)..(maxOf(start.y, end.y) + threshold)
    }
    if (points.size == 1) return (point - renderedPagePoint(points.first(), size)).getDistance() < threshold
    // 画成平滑曲线的笔迹沿同一条曲线算距离；压感钢笔画的就是过各点的折线轮廓
    if (usesSmoothCenterline(kind, points.size, pressures.size)) {
        // 展平误差取命中半径的 1/8：像素页面和 1×1 归一化页面（legacyEraseTarget）都适用
        return forEachSmoothSegment(points, threshold / 8f, { renderedPagePoint(it, size) }) { from, to ->
            distanceToSegment(point, from, to) < threshold
        }
    }
    for (index in 1 until points.size) {
        val start = renderedPagePoint(points[index - 1], size)
        if (distanceToSegment(point, start, renderedPagePoint(points[index], size)) < threshold) return true
    }
    return false
}

private fun distanceToSegment(point: Offset, start: Offset, end: Offset): Float {
    val direction = end - start
    val relative = point - start
    val length = direction.getDistanceSquared()
    val progress = if (length > 0f) {
        ((relative.x * direction.x + relative.y * direction.y) / length).coerceIn(0f, 1f)
    } else 0f
    return (relative - direction * progress).getDistance()
}
