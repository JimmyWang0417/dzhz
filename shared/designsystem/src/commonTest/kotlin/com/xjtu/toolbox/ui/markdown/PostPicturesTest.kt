package com.xjtu.toolbox.ui.markdown

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import com.mikepenz.markdown.model.ImageWidth
import com.mikepenz.markdown.utils.resolveImageLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.MarkdownParser

class PostPicturesTest {
    private val shot = "https://github.com/user-attachments/assets/1"
    private val badge = "https://img.shields.io/badge/a-b"

    private fun split(markdown: String): List<String>? {
        val paragraph = MarkdownParser(GFMFlavourDescriptor()).buildMarkdownTreeFromString(markdown).children.first()
        fun text(nodes: List<ASTNode>) = nodes.joinToString("") { markdown.substring(it.startOffset, it.endOffset) }
        return splitAtPictures(paragraph) { node ->
            val url = if (node.type == MarkdownElementTypes.IMAGE) node.resolveImageLink(markdown, null) else null
            url?.takeUnless { isSmallPicture(it, null) }?.let { PostPart.Image(it, "", null, null) }
        }?.map { piece ->
            when (piece) {
                is ParagraphPiece.Picture -> "图 ${piece.image.url}"
                is ParagraphPiece.Words -> text(piece.nodes)
            }
        }
    }

    @Test
    fun `同一行的截图单独成块，前后文字和徽章都留着`() {
        assertEquals(listOf("说明", "图 $shot", "后面 ![b]($badge)"), split("说明![a]($shot)\n后面 ![b]($badge)"))
        assertEquals(listOf("图 $shot"), split("**![a]($shot)**"))
        assertEquals(listOf("看", "图 $shot"), split("看[![a]($shot)](https://example.com)"))
        assertEquals(listOf("图 $shot"), split("[![a]($shot)][1]\n\n[1]: https://example.com"))
    }

    @Test
    fun `没有截图的段落不拆`() {
        assertNull(split("只有文字和 ![b]($badge)"))
    }

    @Test
    fun `写明很小的图留在行内`() {
        val sizes = declaredPictureSizes("""<img src="$shot" width="16"> <img width="600" height="400" src="$badge">""")
        assertEquals(true, isSmallPicture(shot, sizes[shot]))
        assertEquals(false, isSmallPicture(badge, sizes[badge]))
    }

    @Test
    fun `行内小图不超过正文行高，写了高度的按写的来`() {
        val pictures = InlinePictures(mapOf(shot to DeclaredSize(null, 16)))
        fun height(url: String) =
            pictures.placeholderConfig(url, Density(3f), Size(900f, 60f), ImageWidth.IMAGE_WIDTH, Size(460f, 460f)).size.height
        assertEquals(16f, height(shot), 0.01f)
        assertEquals(24f, height(badge), 0.01f)
        val narrow = InlinePictures(mapOf(shot to DeclaredSize(16, null)))
        val size = narrow.placeholderConfig(shot, Density(3f), Size(900f, 60f), ImageWidth.IMAGE_WIDTH, Size(460f, 460f)).size
        assertEquals(16f, size.width, 0.01f)
    }

    @Test
    fun `行内占位只看宽度，外层高度怎么变都一样`() {
        val pictures = InlinePictures(emptyMap())
        fun place(containerHeight: Float, image: Size) =
            pictures.placeholderConfig(shot, Density(2f), Size(600f, containerHeight), ImageWidth.IMAGE_WIDTH, image).size
        val image = Size(1080f, 2400f)
        assertEquals(place(100f, image), place(5000f, image))
        assertEquals(place(100f, Size.Unspecified), place(5000f, Size.Unspecified))
        assertEquals(299.5f, place(100f, image).width, 0.01f)
    }
}
