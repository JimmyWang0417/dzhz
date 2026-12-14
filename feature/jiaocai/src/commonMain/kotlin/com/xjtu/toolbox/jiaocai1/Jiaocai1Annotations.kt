package com.xjtu.toolbox.jiaocai1

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

enum class Jiaocai1AnnotationKind { Ink, Highlight, Note, Highlighter }

data class Jiaocai1PenWidthRange(
    val minPercent: Int,
    val maxPercent: Int,
    val defaultPercent: Int,
)

val JIAOCAI_STROKE_WIDTH_RANGE = 20f..300f

internal fun Jiaocai1AnnotationKind.strokeWidthFraction(percent: Float?): Float {
    val base = if (this == Jiaocai1AnnotationKind.Highlighter) 0.023f else 0.0055f
    return base * ((percent ?: 100f) / 100f)
}

data class Jiaocai1PenColor(val label: String, val argb: Int)

data class Jiaocai1PenPalette(
    val ink: List<Jiaocai1PenColor>,
    val highlighter: List<Jiaocai1PenColor>,
    val inkWidths: Jiaocai1PenWidthRange? = null,
    val highlighterWidths: Jiaocai1PenWidthRange? = null,
)

@OptIn(ExperimentalUuidApi::class)
data class Jiaocai1Annotation(
    val kind: Jiaocai1AnnotationKind,
    val points: List<Offset>,
    val text: String = "",
    val id: String = Uuid.random().toString(),
    val argb: Int? = null,
    val pressures: List<Float> = emptyList(),
    val strokeWidthPercent: Float? = null,
)

interface Jiaocai1AnnotationStore {
    suspend fun load(page: String): List<Jiaocai1Annotation>
    suspend fun update(
        page: String,
        change: (List<Jiaocai1Annotation>) -> List<Jiaocai1Annotation>,
    ): List<Jiaocai1Annotation>
}

const val JIAOCAI_ANNOTATION_UNITS = 10_000
const val JIAOCAI_MAX_ANNOTATIONS = 256
const val JIAOCAI_MAX_STROKE_POINTS = 768
const val JIAOCAI_MAX_NOTE_LENGTH = 1000

internal fun fitTextbookPage(viewport: IntSize, bitmap: IntSize): IntSize {
    val scale = min(viewport.width.toFloat() / bitmap.width, viewport.height.toFloat() / bitmap.height)
    return IntSize(
        (bitmap.width * scale).roundToInt().coerceIn(0, viewport.width),
        (bitmap.height * scale).roundToInt().coerceIn(0, viewport.height),
    )
}

internal fun normalizedPagePoint(point: Offset, size: IntSize): Offset = Offset(
    (point.x / size.width).coerceIn(0f, 1f),
    (point.y / size.height).coerceIn(0f, 1f),
)

internal fun renderedPagePoint(point: Offset, size: Size): Offset =
    Offset(point.x * size.width, point.y * size.height)
