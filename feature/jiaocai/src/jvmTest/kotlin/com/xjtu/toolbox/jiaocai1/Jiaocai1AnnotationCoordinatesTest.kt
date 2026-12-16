package com.xjtu.toolbox.jiaocai1

import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.scene.ComposeScenePointer
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.assertEquals

class Jiaocai1AnnotationCoordinatesTest {
    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun twoPenStrokesSaveEvenWhenATouchStaysDown() = runBlocking {
        var saved = emptyList<Jiaocai1Annotation>()
        val store = object : Jiaocai1AnnotationStore {
            override suspend fun load(page: String) = saved
            override suspend fun update(page: String, change: (List<Jiaocai1Annotation>) -> List<Jiaocai1Annotation>) =
                change(saved).also { saved = it }
        }
        val controls = TextbookPenControls(null, store, this).apply { tool = TextbookPenTool.Ink }
        val scene = ImageComposeScene(100, 100) {
            AnnotatedTextbookPage(remember { ImageBitmap(100, 100) }, "教材", "1", controls)
        }
        try {
            scene.render()
            val palm = ComposeScenePointer(PointerId(0), Offset(90f, 90f), true, PointerType.Touch)
            var time = 0L
            fun send(type: PointerEventType, vararg pens: ComposeScenePointer) =
                scene.sendPointerEvent(type, listOf(palm) + pens, timeMillis = ++time)

            send(PointerEventType.Press)
            fun stroke(id: Long, y: Float) {
                send(PointerEventType.Press, ComposeScenePointer(PointerId(id), Offset(10f, y), true, PointerType.Stylus))
                send(PointerEventType.Move, ComposeScenePointer(PointerId(id), Offset(40f, y), true, PointerType.Stylus))
                send(PointerEventType.Release, ComposeScenePointer(PointerId(id), Offset(60f, y), false, PointerType.Stylus))
            }
            stroke(1, 20f)
            stroke(2, 30f)

            assertEquals(
                listOf(
                    listOf(Offset(0.1f, 0.2f), Offset(0.4f, 0.2f), Offset(0.6f, 0.2f)),
                    listOf(Offset(0.1f, 0.3f), Offset(0.4f, 0.3f), Offset(0.6f, 0.3f)),
                ),
                saved.map { it.points },
            )
        } finally {
            scene.close()
        }
    }

    @Test
    fun annotationKeepsItsPagePositionWhenOrientationChanges() {
        val imageSize = IntSize(600, 800)
        val portrait = fitTextbookPage(IntSize(900, 1400), imageSize)
        val landscape = fitTextbookPage(IntSize(1400, 800), imageSize)
        assertEquals(IntSize(900, 1200), portrait)
        assertEquals(IntSize(600, 800), landscape)

        val saved = normalizedPagePoint(Offset(225f, 900f), portrait)
        val displayed = renderedPagePoint(saved, Size(landscape.width.toFloat(), landscape.height.toFloat()))
        assertEquals(Offset(0.25f, 0.75f), saved)
        assertEquals(Offset(150f, 600f), displayed)
    }

    @Test
    fun penDraggedOutsidePageStaysWithinImageCoordinates() {
        assertEquals(
            Offset(0f, 1f),
            normalizedPagePoint(Offset(-15f, 500f), IntSize(300, 400)),
        )
    }
    @Test
    fun rapidStrokesUndoAndRedoPersistInOrder() = runBlocking {
        val firstWrite = CompletableDeferred<Unit>()
        var saved = emptyList<Jiaocai1Annotation>()
        val store = object : Jiaocai1AnnotationStore {
            override suspend fun load(page: String) = saved
            override suspend fun update(
                page: String,
                change: (List<Jiaocai1Annotation>) -> List<Jiaocai1Annotation>,
            ): List<Jiaocai1Annotation> {
                firstWrite.await()
                saved = change(saved)
                return saved
            }
        }
        val controls = TextbookPenControls(null, store, this)
        val editor = controls.editorFor("1")
        editor.load()
        val otherPage = controls.editorFor("2")
        val ink = Jiaocai1Annotation(Jiaocai1AnnotationKind.Ink, listOf(Offset(0.4f, 0.5f)))
        val highlighter = Jiaocai1Annotation(Jiaocai1AnnotationKind.Highlighter, listOf(Offset(0.2f, 0.4f)))
        try {
            editor.add(ink)
            editor.add(highlighter)
            val reopened = controls.editorFor("1")
            reopened.load()
            assertSame(editor, reopened)
            controls.selectPage("2", "第二页")
            assertSame(otherPage, controls.activeEditor)
            controls.selectPage("1", "第一页")
            assertSame(reopened, controls.activeEditor)
            reopened.undo()
            assertEquals(listOf(ink), reopened.marks)
            assertTrue(reopened.canRedo)
            reopened.redo()
            assertEquals(listOf(ink, highlighter), reopened.marks)
            assertFalse(reopened.canRedo)
        } finally {
            firstWrite.complete(Unit)
        }
        yield()
        assertEquals(listOf(ink, highlighter), saved)
    }

    @Test
    fun freehandHighlighterHitFollowsTheStrokeAndLegacyRectangleKeepsItsArea() {
        val points = listOf(Offset(0.2f, 0.2f), Offset(0.8f, 0.8f))
        val freehand = Jiaocai1Annotation(Jiaocai1AnnotationKind.Highlighter, points)
        val legacy = Jiaocai1Annotation(Jiaocai1AnnotationKind.Highlight, points)
        val page = Size(600f, 900f)
        assertTrue(freehand.isNear(Offset(0.5f, 0.5f), page))
        assertFalse(freehand.isNear(Offset(0.25f, 0.75f), page))
        assertTrue(legacy.isNear(Offset(0.25f, 0.75f), page))
    }

    @Test
    fun eraserFollowsTheSmoothedCurveThatIsActuallyDrawn() {
        // 稀疏的三点笔迹画出来是过 (0.45, 0.6) 的平滑曲线，原拐点 (0.5, 0.9) 那里是空白
        val points = listOf(Offset(0.1f, 0.1f), Offset(0.5f, 0.9f), Offset(0.9f, 0.1f))
        val page = Size(1000f, 1000f)
        val plain = Jiaocai1Annotation(Jiaocai1AnnotationKind.Ink, points)
        val highlighter = Jiaocai1Annotation(Jiaocai1AnnotationKind.Highlighter, points)
        val pressure = plain.copy(pressures = listOf(0.5f, 0.5f, 0.5f))

        for (mark in listOf(plain, highlighter)) {
            assertTrue(mark.isNear(Offset(0.45f, 0.6f), page), "${mark.kind} on the curve")
            assertFalse(mark.isNear(Offset(0.5f, 0.9f), page), "${mark.kind} at the blank corner")
            assertTrue(mark.isNear(Offset(0.9f, 0.1f), page), "${mark.kind} at the end point")
        }
        // 压感钢笔画的就是过各点的折线轮廓，拐点上有墨
        assertTrue(pressure.isNear(Offset(0.5f, 0.9f), page))

        // 无调色板的点按擦除走 1×1 归一化页面，展平精度也得跟上
        val onCurve = Offset(0.45f, 0.6f)
        assertEquals(plain.id, legacyEraseTarget(listOf(plain), onCurve, onCurve))
        assertNull(legacyEraseTarget(listOf(plain), Offset(0.5f, 0.9f), Offset(0.5f, 0.9f)))
    }

    @Test
    fun legacyEraserRequiresATapOnTheMark() {
        val mark = Jiaocai1Annotation(Jiaocai1AnnotationKind.Ink, listOf(Offset(0.5f, 0.5f)))
        val point = mark.points.single()
        assertEquals(mark.id, legacyEraseTarget(listOf(mark), point, Offset(0.51f, 0.51f)))
        assertNull(legacyEraseTarget(listOf(mark), point, Offset(0.8f, 0.8f)))
        assertNull(legacyEraseTarget(listOf(mark), Offset(0.52f, 0.52f), Offset(0.53f, 0.53f)))
    }

    @Test
    fun eraseSweepKeepsCrossingsWithBothEndpointsOutsideTheBounds() {
        val page = Size(600f, 900f)
        val bounds = Rect(0.4f, 0.45f, 0.6f, 0.55f)
        assertTrue(sweepOverlapsBounds(Offset(0.2f, 0.5f), Offset(0.8f, 0.5f), bounds, page, 10f))
        assertTrue(sweepOverlapsBounds(Offset(0.2f, 0.44f), Offset(0.8f, 0.44f), bounds, page, 10f))
        assertFalse(sweepOverlapsBounds(Offset(0.2f, 0.4f), Offset(0.8f, 0.4f), bounds, page, 10f))
    }

    @Test
    fun oldStrokesKeepTheirWidthAndWideHighlighterCanBeErasedAtItsEdge() {
        val points = listOf(Offset(0.2f, 0.5f), Offset(0.8f, 0.5f))
        val kind = Jiaocai1AnnotationKind.Highlighter
        val legacy = Jiaocai1Annotation(kind, points)
        val wide = legacy.copy(strokeWidthPercent = 200f)
        val page = Size(1000f, 1000f)
        assertEquals(kind.strokeWidthFraction(100f), kind.strokeWidthFraction(null))
        assertTrue(Jiaocai1AnnotationKind.Ink.strokeWidthFraction(70f) <
            Jiaocai1AnnotationKind.Ink.strokeWidthFraction(null))
        assertFalse(legacy.isNear(Offset(0.5f, 0.52f), page))
        assertTrue(wide.isNear(Offset(0.5f, 0.52f), page))
    }

    @Test
    fun fallbackDotsOnlyApplyPressureToHandwritingWithAnExplicitWidth() {
        val width = 8f
        val ink = Jiaocai1AnnotationKind.Ink
        assertEquals(4f, fallbackDotRadius(width, ink, null, 1f))
        assertEquals(4f, fallbackDotRadius(width, ink, null, 0.1f))
        assertEquals(6.6f, fallbackDotRadius(width, ink, 100f, 1f), absoluteTolerance = 0.001f)
        assertEquals(4f, fallbackDotRadius(width, Jiaocai1AnnotationKind.Highlighter, 100f, 1f))
    }

}
