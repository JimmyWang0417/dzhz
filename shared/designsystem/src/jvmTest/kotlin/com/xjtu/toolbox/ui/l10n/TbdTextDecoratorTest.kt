package com.xjtu.toolbox.ui.l10n

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.VerbatimTtsAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.l10n.L10nTbdMarkers
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import io.github.dzhz.ui.controls.LocalTextDecorator
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.TextDecorator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TbdTextDecoratorTest {
    private val s = L10nTbdMarkers.START
    private val e = L10nTbdMarkers.END
    private val badge = TbdTextDecorator.BADGE_TEXT

    @Test
    fun plainTextReturnsNullOnFastPath() {
        assertNull(TbdTextDecorator.decorate("Plain text"))
        assertNull(TbdTextDecorator.decorate("Entries marked \"(?)\" are tentative"))
        assertNull(TbdTextDecorator.decorate(buildAnnotatedString { append("Rich plain") }))
    }

    @Test
    fun decoratesStringWithSuperscriptBadgesAndOverlay() {
        val result = TbdTextDecorator.decorate("Hold ${s}Xiaodai${e} and ${s}Dafeiyu${e}.")
        assertNotNull(result)
        assertEquals("Hold Xiaodai${badge} and Dafeiyu${badge}.", result.text.text)
        assertEquals(2, result.text.spanStyles.size)
        assertNotNull(result.drawOverlay)
    }

    @Test
    fun decoratesAnnotatedStringPreservingExistingSpansAndAnnotations() {
        val input = buildAnnotatedString {
            appendInlineContent("icon", "*")
            append(" ")
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Color.Red)) {
                pushTtsAnnotation(VerbatimTtsAnnotation("Xiao dai"))
                append("${s}Xiaodai${e}")
                pop()
            }
            append(" ready")
        }
        val result = TbdTextDecorator.decorate(input)
        assertNotNull(result)
        assertEquals("* Xiaodai${badge} ready", result.text.text)
        assertNotNull(result.drawOverlay)

        // 原有的粗体红字 span、TtsAnnotation 与 inlineContent 注解必须保留并重映射到新坐标
        assertTrue(result.text.spanStyles.any { it.item.fontWeight == FontWeight.Bold && it.item.color == Color.Red })
        assertTrue(result.text.getStringAnnotations(0, result.text.length).any { it.item == "icon" })
        assertTrue(result.text.getTtsAnnotations(0, result.text.length).any { it.item == VerbatimTtsAnnotation("Xiao dai") })
    }

    @Test
    fun malformedLoneMarkerStripsControlCharWithoutOverlay() {
        val result = TbdTextDecorator.decorate("Oops${s}only")
        assertNotNull(result)
        assertEquals("Oopsonly", result.text.text)
        assertNull(result.drawOverlay)
    }

    @Test
    fun themeProvidesTbdTextDecoratorAndRendersMultilineWithoutCrash() {
        var observedDecorator: TextDecorator? = null
        var layoutResult: TextLayoutResult? = null
        var inlineRendered = false

        val richSample = buildAnnotatedString {
            appendInlineContent("dot", "*")
            append(" Switch between ${s}Classic Xiaodai Assistant${e} and ${s}Dafeiyu${e} quickly.")
        }
        val inlineMap = mapOf(
            "dot" to InlineTextContent(
                Placeholder(8.sp, 8.sp, PlaceholderVerticalAlign.TextCenter),
            ) {
                inlineRendered = true
                Box(Modifier.size(8.dp))
            },
        )

        val scene = ImageComposeScene(width = 160, height = 240, density = Density(2f)) {
            XJTUToolBoxTheme(applySystemBars = false) {
                observedDecorator = LocalTextDecorator.current
                Text(
                    text = richSample,
                    modifier = Modifier.width(120.dp),
                    inlineContent = inlineMap,
                    onTextLayout = { layoutResult = it },
                )
            }
        }
        try {
            scene.render().close()
            assertSame(TbdTextDecorator, observedDecorator)
            assertTrue(inlineRendered)
            val layout = assertNotNull(layoutResult)
            assertTrue(layout.lineCount >= 2, "Expected multiline wrap, got ${layout.lineCount}")
            assertTrue(layout.layoutInput.text.text.contains("Classic Xiaodai Assistant${badge}"))
            assertTrue(layout.layoutInput.text.text.contains("Dafeiyu${badge}"))
        } finally {
            scene.close()
        }
    }
}
