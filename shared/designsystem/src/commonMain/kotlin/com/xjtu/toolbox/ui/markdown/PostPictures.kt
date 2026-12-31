package com.xjtu.toolbox.ui.markdown

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.annotator.annotatorSettings
import com.mikepenz.markdown.annotator.buildMarkdownAnnotatedString
import com.mikepenz.markdown.compose.LocalMarkdownDimens
import com.mikepenz.markdown.compose.LocalReferenceLinkHandler
import com.mikepenz.markdown.compose.components.MarkdownComponentModel
import com.mikepenz.markdown.compose.elements.LocalTableRowIndex
import com.mikepenz.markdown.compose.elements.MarkdownHeader
import com.mikepenz.markdown.compose.elements.MarkdownParagraph
import com.mikepenz.markdown.compose.elements.MarkdownTable
import com.mikepenz.markdown.compose.elements.MarkdownTableBasicText
import com.mikepenz.markdown.compose.elements.MarkdownTableHeader
import com.mikepenz.markdown.compose.elements.MarkdownTableRow
import com.mikepenz.markdown.compose.elements.MarkdownText
import com.mikepenz.markdown.model.ImageData
import com.mikepenz.markdown.model.ImageTransformer
import com.mikepenz.markdown.model.ImageWidth
import com.mikepenz.markdown.model.PlaceholderConfig
import com.mikepenz.markdown.utils.resolveImageAlt
import com.mikepenz.markdown.utils.resolveImageLink
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.media.PictureBox
import io.github.dzhz.ui.media.PictureState
import io.github.dzhz.ui.media.PictureViewer
import io.github.dzhz.ui.overlay.ElementAnchor
import io.github.dzhz.ui.overlay.elementAnchor
import io.github.dzhz.ui.overlay.rememberElementAnchor
import io.github.dzhz.ui.theme.DzhzTheme
import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMTokenTypes

// 正文图片的大小只由这个文件决定：只看宽度和图片自己的比例，加载慢、失败、重试都不改高度，
// 第一次知道真实大小时变一次（#1397）。

/** 图片的宽高，来自 `<img width height>`；只写了一个的另一个为 null。 */
internal data class DeclaredSize(val width: Int?, val height: Int?)

internal fun declaredPictureSizes(markdown: String): Map<String, DeclaredSize> {
    if (!markdown.contains("<img", ignoreCase = true)) return emptyMap()
    return HTML_IMG.findAll(markdown).mapNotNull { tag ->
        val attrs = tag.groupValues[1]
        val src = htmlAttr(attrs, "src") ?: return@mapNotNull null
        src to DeclaredSize(htmlAttr(attrs, "width")?.toIntOrNull(), htmlAttr(attrs, "height")?.toIntOrNull())
    }.toMap()
}

/** 徽章、表情这类和文字排在一行的小图；其余的都按整块画。 */
private val SMALL_PICTURE = Regex("""shields\.io|badge|/emoji/""", RegexOption.IGNORE_CASE)

internal fun isSmallPicture(url: String, declared: DeclaredSize?): Boolean {
    val side = declared?.height ?: declared?.width
    return if (side != null) side <= 32 else SMALL_PICTURE.containsMatchIn(url)
}

private const val SMALL_DP = 20f
/** 行内小图最高画多高。不超过正文行高，否则安卓上会压到上一行。 */
private const val SMALL_MAX_DP = 24f
private const val UNKNOWN_SIDE_DP = 200f

/**
 * 留在行内的图：徽章、表情这类小图。
 * 库自己的占位会看外层高度，外层高度又由这张图撑出来，两边互相牵着变；这里只看宽度。
 */
internal class InlinePictures(private val declared: Map<String, DeclaredSize>) : ImageTransformer {
    private val source = githubPictures.inlineImages

    @Composable
    override fun transform(link: String): ImageData? = source.transform(link)

    @Composable
    override fun intrinsicSize(painter: Painter): Size = source.intrinsicSize(painter)

    override fun placeholderConfig(
        link: String,
        density: Density,
        containerSize: Size,
        imageWidth: ImageWidth,
        imageSize: Size,
        imageSizeChanged: ((link: String, Size) -> Unit)?,
    ): PlaceholderConfig {
        // 留 1 像素：换算时多出一点，整张图就被当成放不下
        val widest = if (containerSize.isUnspecified) Float.MAX_VALUE else (containerSize.width - 1f).coerceAtLeast(1f) / density.density
        val written = declared[link]
        val small = isSmallPicture(link, written)
        if (imageSize.isUnspecified || imageSize.width <= 0f || imageSize.height <= 0f) {
            val side = if (small) SMALL_DP else minOf(UNKNOWN_SIDE_DP, widest)
            return PlaceholderConfig(Size(side, side))
        }
        val tallest = if (small) minOf(SMALL_MAX_DP, written?.height?.toFloat() ?: SMALL_MAX_DP) else Float.MAX_VALUE
        val scale = minOf(1f, minOf(widest, written?.width?.toFloat() ?: widest) / imageSize.width, tallest / imageSize.height)
        return PlaceholderConfig(Size(imageSize.width * scale, imageSize.height * scale))
    }
}

/** 一段文字按大图拆开的一截。 */
internal sealed interface ParagraphPiece {
    data class Words(val nodes: List<ASTNode>) : ParagraphPiece
    data class Picture(val image: PostPart.Image) : ParagraphPiece
}

private val BLANKS = setOf(
    MarkdownTokenTypes.EOL, MarkdownTokenTypes.WHITE_SPACE, MarkdownTokenTypes.HARD_LINE_BREAK, MarkdownTokenTypes.BLOCK_QUOTE,
)

/** 把和文字写在同一行的大图拆出来；没有大图时返回 null，照常画。 */
internal fun splitAtPictures(inline: ASTNode, pictureOf: (ASTNode) -> PostPart.Image?): List<ParagraphPiece>? {
    fun holdsPicture(node: ASTNode): Boolean = pictureOf(node) != null || node.children.any(::holdsPicture)
    if (!holdsPicture(inline)) return null
    val pieces = mutableListOf<ParagraphPiece>()
    val words = mutableListOf<ASTNode>()
    fun flush() {
        val trimmed = words.dropWhile { it.type in BLANKS }.dropLastWhile { it.type in BLANKS }
        if (trimmed.isNotEmpty()) pieces += ParagraphPiece.Words(trimmed)
        words.clear()
    }
    fun visit(nodes: List<ASTNode>): Unit = nodes.forEach { node ->
        val picture = pictureOf(node)
        if (picture != null) { flush(); pieces += ParagraphPiece.Picture(picture); return@forEach }
        if (!holdsPicture(node)) { words += node; return@forEach }
        // 图片外面套的链接、加粗不保留，只留图和其余文字
        val label = node.children.firstOrNull { it.type == MarkdownElementTypes.LINK_TEXT }
        if (label != null) visit(label.children.drop(1).dropLast(1))
        else visit(node.children.filterNot { it.type == MarkdownTokenTypes.EMPH || it.type.name == "~" })
    }
    visit(inline.children)
    flush()
    return pieces
}

/**
 * 画 [inline] 这一段。文字和截图写在同一行时，截图从一开始就单独成块，不先挤在行里、加载完再换地方。
 * 没有截图的交给 [plain]。
 */
@Composable
private fun PictureWords(
    content: String,
    inline: ASTNode,
    declared: Map<String, DeclaredSize>,
    style: TextStyle,
    modifier: Modifier = Modifier,
    plain: @Composable () -> Unit,
) {
    val references = LocalReferenceLinkHandler.current
    val pieces = remember(inline, content, declared) {
        splitAtPictures(inline) { node ->
            if (node.type != MarkdownElementTypes.IMAGE) return@splitAtPictures null
            val url = node.resolveImageLink(content, references)?.takeIf { it.isNotBlank() } ?: return@splitAtPictures null
            val size = declared[url]
            if (isSmallPicture(url, size)) null
            else PostPart.Image(url, node.resolveImageAlt(content).orEmpty(), size?.width, size?.height)
        }
    }
    if (pieces == null) return plain()
    val settings = annotatorSettings()
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        pieces.forEach { piece ->
            when (piece) {
                is ParagraphPiece.Picture -> PostImage(piece.image)
                is ParagraphPiece.Words -> MarkdownText(
                    content = buildAnnotatedString {
                        pushStyle(style.toSpanStyle())
                        buildMarkdownAnnotatedString(content, piece.nodes, settings)
                        pop()
                    },
                    node = inline,
                    style = style,
                )
            }
        }
    }
}

@Composable
internal fun PictureParagraph(model: MarkdownComponentModel, declared: Map<String, DeclaredSize>) {
    val style = model.typography.paragraph
    PictureWords(model.content, model.node, declared, style) { MarkdownParagraph(model.content, model.node, style = style) }
}

@Composable
internal fun PictureHeading(
    model: MarkdownComponentModel,
    declared: Map<String, DeclaredSize>,
    style: TextStyle,
    words: IElementType = MarkdownTokenTypes.ATX_CONTENT,
) {
    val inline = remember(model.node, words) { model.node.children.firstOrNull { it.type == words } } ?: model.node
    PictureWords(model.content, inline, declared, style, Modifier.semantics { heading() }) {
        MarkdownHeader(model.content, model.node, style, words)
    }
}

private fun ASTNode.holdsImage(): Boolean = type == MarkdownElementTypes.IMAGE || children.any { it.holdsImage() }

/** 表格。库的格子只排一行，文字后面的图会被挤掉；有图的行按上面的办法画。 */
@Composable
internal fun PictureTable(model: MarkdownComponentModel, declared: Map<String, DeclaredSize>) {
    MarkdownTable(
        model.content, model.node, model.typography.table,
        headerBlock = { content, row, width, style ->
            if (row.holdsImage()) PictureRow(content, row, declared, width, style.copy(fontWeight = FontWeight.Bold), index = 0)
            else MarkdownTableHeader(content, row, width, style)
        },
        rowBlock = { content, row, width, style ->
            if (row.holdsImage()) PictureRow(content, row, declared, width, style, index = LocalTableRowIndex.current)
            else MarkdownTableRow(content, row, width, style)
        },
    )
}

/** 表格里有图的一行，[index] 是第几行，表头是 0。 */
@Composable
private fun PictureRow(content: String, row: ASTNode, declared: Map<String, DeclaredSize>, width: Dp, style: TextStyle, index: Int) {
    val padding = LocalMarkdownDimens.current.tableCellPadding
    Row(Modifier.widthIn(min = width), verticalAlignment = Alignment.CenterVertically) {
        row.children.filter { it.type == GFMTokenTypes.CELL }.forEachIndexed { column, cell ->
            Box(
                Modifier.padding(padding).weight(1f).semantics {
                    if (index == 0) heading()
                    collectionItemInfo = CollectionItemInfo(rowIndex = index, rowSpan = 1, columnIndex = column, columnSpan = 1)
                },
            ) {
                PictureWords(content, cell, declared, style) { MarkdownTableBasicText(content, cell, style) }
            }
        }
    }
}

/** 一张图的宽高比，和它自己有多宽；比屏幕宽的不记宽度，排版时占满就行。 */
private class PictureShape(val ratio: Float, val width: Float?)

/**
 * 见过的图是什么形状。第一次加载出来就记下，之后不改：评论滚出屏幕又滚回来、失败后重试，
 * 都按同一个大小占位。只在主线程读写。
 */
private object PictureShapes {
    private const val MAX = 300
    private val shapes = LinkedHashMap<String, PictureShape>()

    operator fun get(url: String): PictureShape? = shapes[url]

    /** [decodedFor] 是按多宽解码的：解出来有这么宽，说明原图至少这么宽，不能当成它自己的宽度。 */
    fun learn(url: String, size: Size, decodedFor: Int) {
        if (size.isUnspecified || size.width <= 0f || size.height <= 0f || url in shapes) return
        if (shapes.size >= MAX) shapes.remove(shapes.keys.first())
        shapes[url] = PictureShape(size.width / size.height, size.width.takeIf { it < decodedFor })
    }
}

/**
 * 正文里的一张图：知道比例就一次占好位，不知道先占一块，加载完平滑变到真实比例。
 * 加载中是一块呼吸的底色；失败了（GitHub 图床在国内常连不上，桌面和 Web 端也没配网络取图）点一下重试，
 * 或者去浏览器里打开；加载好了点开全屏缩放。
 */
@Composable
internal fun PostImage(image: PostPart.Image) {
    // 列表里的缩略图已在内存里：大图到之前先用它垫着，就不再从底色变清；比例也跟它走，点开时就占好位
    val preview = githubPictures.previewSize(image.url)
    var ratio by remember(image.url) {
        mutableStateOf(ratioOf(image.width, image.height) ?: PictureShapes[image.url]?.ratio ?: preview?.let { it.width / it.height })
    }
    // 图片本身有多宽就最多画多宽，小图不拉大
    var ownWidth by remember(image.url) { mutableStateOf(image.width?.toFloat() ?: PictureShapes[image.url]?.width) }
    val supported = remember(image.url) { githubPictures.supports(image.url) }
    var status by remember(image.url) {
        mutableStateOf(if (supported) ImageStatus.LOADING else ImageStatus.FAILED)
    }
    // 换个 attempt 就重建图片组件重新请求；失败的请求 Coil 不缓存
    var attempt by remember(image.url) { mutableStateOf(0) }
    var viewing by remember { mutableStateOf(false) }
    // 按屏宽解码、高不限（#384）：不给尺寸时 Coil 按首帧那块 180dp 高的占位去缩图，
    // 盒子按真实比例撑开后显示的还是那张小图，于是发糊
    val decodeWidth = LocalWindowInfo.current.containerSize.width.coerceAtLeast(1)
    var placeholder by remember(image.url) { mutableStateOf(preview != null) }
    val extra = LocalMarkdownImageModifier.current?.invoke(image.url) ?: Modifier
    // 点开时从这张图长到满屏，关掉缩回来
    val anchor = rememberElementAnchor()
    Box(
        Modifier
            .elementAnchor(anchor)
            .postImageFrame(ownWidth, ratio, extra)
            .clickable(enabled = supported && status != ImageStatus.LOADING) {
                if (status == ImageStatus.FAILED) { status = ImageStatus.LOADING; attempt++ } else viewing = true
            },
        contentAlignment = Alignment.Center,
    ) {
        if (status == ImageStatus.FAILED) PostImageFailed(supported, image.url)
        else key(attempt) {
            PictureBox(
                if (status == ImageStatus.READY || placeholder) PictureState.Ready else PictureState.Loading,
                Modifier.fillMaxSize(), corner = 12.dp,
            ) {
                githubPictures.Render(
                    image.url, image.alt.ifBlank { null }, Modifier.fillMaxSize(), decodeWidth,
                    onLoading = { placeholder = it },
                    onError = { status = ImageStatus.FAILED },
                    onReady = { size ->
                        status = ImageStatus.READY
                        PictureShapes.learn(image.url, size, decodeWidth)
                        PictureShapes[image.url]?.let { known ->
                            if (ratio == null) ratio = known.ratio
                            if (ownWidth == null) ownWidth = known.width
                        }
                    },
                )
            }
        }
    }
    if (supported) ImageViewer(viewing, image.url, image.alt, decodeWidth, ratio, anchor, onDismiss = { viewing = false })
}

private enum class ImageStatus { LOADING, READY, FAILED }

private fun ratioOf(width: Int?, height: Int?): Float? {
    val w = width?.takeIf { it > 0 } ?: return null
    val h = height?.takeIf { it > 0 } ?: return null
    return w.toFloat() / h
}

@Composable
private fun Modifier.postImageFrame(ownWidth: Float?, ratio: Float?, extra: Modifier): Modifier {
    val maxWidth = if (ownWidth != null && ownWidth > 0f) Modifier.widthIn(max = ownWidth.dp) else Modifier
    val sized = ratio?.let { Modifier.aspectRatio(it.coerceIn(0.25f, 4f)) } ?: Modifier.height(180.dp)
    return this
        .then(maxWidth)
        .fillMaxWidth()
        .animateContentSize()
        .then(sized)
        .then(extra)
        .clip(RoundedCornerShape(12.dp))
        .background(DzhzTheme.colors.ink.copy(alpha = 0.05f))
}

@Composable
private fun PostImageFailed(supported: Boolean, url: String) {
    val summary = DzhzTheme.colors.muted
    val uriHandler = LocalUriHandler.current
    val strings = CommonStrings.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Outlined.BrokenImage, contentDescription = null, tint = summary)
        Text(
            if (supported) strings.markdownImageLoadFailed else strings.markdownImageSourceUnsupported,
            style = DzhzTheme.type.note, color = summary,
        )
        TextLink(strings.markdownOpenInBrowser, { runCatching { uriHandler.openUri(url) } })
    }
}

/** 正文图片全屏查看：从图上长出来，双指缩放、双击放大，没放大时单击、下拉或点关闭都收回去。 */
@Composable
private fun ImageViewer(
    open: Boolean, url: String, alt: String, thumbWidth: Int, ratio: Float?, anchor: ElementAnchor, onDismiss: () -> Unit,
) {
    val strings = CommonStrings.current
    PictureViewer(open, onDismiss, description = alt.ifBlank { strings.markdownImageAlt }, anchor = { anchor }, ratio = { ratio }) { _, zoom ->
        // 原图到之前先用正文里那张垫着，放大的过程不会是一片黑
        var ready by remember(url) { mutableStateOf(false) }
        if (!ready) githubPictures.Render(url, null, zoom, thumbWidth)
        githubPictures.Render(url, null, zoom, width = null, onReady = { ready = true })
    }
}

