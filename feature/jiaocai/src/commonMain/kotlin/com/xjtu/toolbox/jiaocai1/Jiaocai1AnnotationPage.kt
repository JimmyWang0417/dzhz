package com.xjtu.toolbox.jiaocai1

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class TextbookPenTool(val label: String) {
    Ink("手写笔"),
    Highlight("荧光笔"),
    Note("点位批注"),
    Erase("擦除"),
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
    var error by mutableStateOf<String?>(null)
        private set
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
                error = null
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                error = "无法读取本页批注"
            } finally {
                loading = false
            }
        }
    }

    fun add(entry: Jiaocai1Annotation) {
        val current = marks ?: return
        if (current.size >= JIAOCAI_MAX_ANNOTATIONS) {
            error = "本页批注数量已达上限"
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
        error = null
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
                    error = "无法保存本页批注"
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
    zoom: () -> Float,
) {
    val editor = remember(controls, pageId) { controls.editorFor(pageId) }
    var noteEditor by remember(editor) { mutableStateOf<NoteEditor?>(null) }
    val draft = remember(editor) { TextbookStrokeDraft() }
    LaunchedEffect(editor) { editor.load() }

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
        zoom = zoom,
        freehandHighlight = controls.palette != null,
        error = editor.error,
        pen = Modifier.textbookPenInput(
            draft, controls, { acceptPen }, { editor.marks.orEmpty() },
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
    zoom: () -> Float,
    freehandHighlight: Boolean,
    error: String?,
    pen: Modifier,
) {
    val inkRenderer = remember(freehandHighlight) { if (freehandHighlight) createTextbookInkRenderer() else null }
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
                    val pageZoom = if (inkRenderer != null) zoom() else 1f
                    marks.forEach { mark ->
                        if (mark.id !in draft.erased) {
                            if (inkRenderer != null && mark.argb != null) {
                                inkRenderer.draw(
                                    this, mark.kind, mark.points, mark.argb, mark.pressures, mark.id, mark.strokeWidthPercent, pageZoom,
                                )
                            } else {
                                drawAnnotation(mark.kind, mark.points, mark.argb, mark.pressures, mark.strokeWidthPercent)
                            }
                        }
                    }
                    val preview = when (draft.activeTool) {
                        TextbookPenTool.Ink -> Jiaocai1AnnotationKind.Ink
                        TextbookPenTool.Highlight -> if (freehandHighlight) Jiaocai1AnnotationKind.Highlighter else Jiaocai1AnnotationKind.Highlight
                        else -> null
                    }
                    if (preview != null && draft.points.isNotEmpty()) {
                        val color = draft.argb
                        if (inkRenderer != null && color != null) {
                            inkRenderer.draw(
                                this, preview, draft.points, color, draft.pressures, draft.key, draft.strokeWidthPercent, pageZoom,
                            )
                        } else {
                            drawAnnotation(
                                preview, draft.points, color, if (freehandHighlight) draft.pressures else emptyList(), draft.strokeWidthPercent,
                            )
                        }
                    }
                }
            }
        }
        error?.let {
            Text(it, color = MiuixTheme.colorScheme.error, modifier = Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun TextbookNoteEditor(target: NoteEditor, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var note by remember(target) { mutableStateOf(target.existing?.text.orEmpty()) }
    OverlayDialog(show = true, title = "点位批注", onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextField(note, { note = it.take(JIAOCAI_MAX_NOTE_LENGTH) }, label = "批注内容",
                maxLines = 5, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton("取消", onDismiss, modifier = Modifier.weight(1f))
                TextButton("保存", { onSave(note.trim()) }, modifier = Modifier.weight(1f), enabled = note.isNotBlank())
            }
        }
    }
}

private class TextbookStrokeDraft {
    val points = mutableStateListOf<Offset>()
    val pressures = mutableStateListOf<Float>()
    val erased = mutableStateMapOf<String, Unit>()
    var activeTool by mutableStateOf<TextbookPenTool?>(null)
        private set
    var key: Any = Any()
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
        key = Any()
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
            key = Any()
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
    acceptPen: () -> Boolean,
    marks: () -> List<Jiaocai1Annotation>,
    startPen: () -> Unit,
    finishPen: (TextbookStrokeDraft) -> Unit,
): Modifier = pointerInput(draft, controls, controls.tool) {
    val penMode = controls.tool ?: return@pointerInput
    awaitEachGesture {
        var pen: PointerId? = null
        try {
            do {
                val event = awaitPointerEvent()
                val activePen = pen
                val change = when {
                    activePen != null -> event.changes.firstOrNull { it.id == activePen }
                    acceptPen() -> event.changes.firstOrNull { it.startsTextbookStroke(size) }
                    else -> null
                }
                if (change != null) {
                    // 系统收走了这次触摸（边缘返回手势、弹窗抢焦点、父视图拦截）：Compose 补发一个「全部抬起」，
                    // 和真抬笔的区别是它一来就已被消费、时间戳没往前走。这半笔不算数，不落盘
                    if (activePen != null && !change.pressed && change.isConsumed &&
                        change.uptimeMillis == change.previousUptimeMillis
                    ) break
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
                        break
                    }
                }
            } while (event.changes.any { it.pressed })
        } finally {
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
    if (pressures.size == points.size && !highlighter) {
        for (index in 1 until points.size) {
            drawLine(
                color,
                renderedPagePoint(points[index - 1], size),
                renderedPagePoint(points[index], size),
                strokeWidth = width * (0.55f + (pressures[index - 1] + pressures[index]) * 0.55f),
                cap = StrokeCap.Round,
            )
        }
    } else {
        val path = Path().apply {
            moveTo(start.x, start.y)
            for (index in 1 until points.size) {
                val point = renderedPagePoint(points[index], size)
                lineTo(point.x, point.y)
            }
        }
        drawPath(path, color, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

internal fun fallbackDotRadius(
    width: Float,
    kind: Jiaocai1AnnotationKind,
    strokeWidthPercent: Float?,
    pressure: Float?,
): Float {
    val pressureScale = if (kind == Jiaocai1AnnotationKind.Ink && strokeWidthPercent != null && pressure != null) {
        0.55f + pressure * 1.1f
    } else {
        1f
    }
    return width * pressureScale / 2f
}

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
    for (index in 1 until points.size) {
        val start = renderedPagePoint(points[index - 1], size)
        val direction = renderedPagePoint(points[index], size) - start
        val relative = point - start
        val length = direction.getDistanceSquared()
        val progress = if (length > 0f) {
            ((relative.x * direction.x + relative.y * direction.y) / length).coerceIn(0f, 1f)
        } else 0f
        if ((relative - direction * progress).getDistance() < threshold) return true
    }
    return false
}
