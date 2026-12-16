// 移植自 COUI-Kit `navigation/NavigationBar.kt`（0.0.1-alpha10）。
//
// 材质滤镜（两层 BlendModeColorFilter）、patch 合成、CouiShadowRenderer 网格投影、边缘光 / 内发光 /
// 轮廓光、跟手形变与按压弹簧都走库里的 `floatingSurfaces`。没有附件时是单主体
// （`CouiFloatingRenderer.standalone()`）；有附件时是双主体（`pair()`）：胶囊 index 1，右边那颗圆
// index 2，两者靠近到 8dp 左右以内就融球。
//
// 宿主接缝：
//   1. selectedIndex 允许 -1（当前页不属于任何一格 → 无高亮）；原厂 require 是 in items.indices。
//   2. 格子内容全由 [itemContent] 画（图标、文字、屁岱机器人、徽标）；原厂的「图标 + 文字」默认画法删了。
//   3. 格子排法是本 App 的：选中格加宽、展开出文字，底下一枚药丸跟着选中项滑；原厂是五格等宽、
//      图标在上文字在下、只靠颜色区分选中。
//   4. 胶囊宽度铺满、左右各 20dp 侧距；原厂为 16dp 侧距 + 136dp 附件预留 + maximumMenuWidth 上限。
package com.xjtu.toolbox.ui.glass.coui

import android.graphics.BlendMode
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.toSize
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.glass.GlassBarAccessory
import com.xjtu.toolbox.ui.glass.LocalGlassBarAccessory

/** 胶囊与右边附件之间的缝：比融球起效的距离（约 8dp）宽一点，静止时是分开的两块玻璃。 */
private val AccessoryGap = 12.dp

/** 附件朝胶囊靠到头走多远：靠到头时两块几乎贴上，液桥最粗。 */
private val AccessoryPull = 9.dp

/** 只负责底栏装配，页面状态和导航提交仍由宿主持有。 */
@Composable
fun NavigationBar(
    modifier: Modifier = Modifier,
    backdrop: CouiBackdrop = checkNotNull(LocalCouiBackdrop.current) {
        "底栏需要显式 backdrop 或 COUI Scaffold 的独立栏位"
    },
    itemCount: Int,
    selectedIndex: Int,
    dark: Boolean = CouiTheme.isDark,
    lightColor: Color = Color.White,
    themeTint: Color = CouiTheme.materialTintFor(dark),
    capsuleShape: Shape = CouiCapsuleShape,
    /** 胶囊右边的圆形附件：玻璃主体由这里画，内容盖在上面，见 [GlassBarAccessory]。 */
    accessory: (@Composable () -> Unit)? = null,
    itemContent: @Composable RowScope.(index: Int, selected: Boolean) -> Unit,
    onSelection: (Int) -> Unit,
) {
    // 宿主接缝：允许 -1（无高亮），原厂为 selectedIndex in items.indices
    require(itemCount > 0 && selectedIndex in -1 until itemCount)
    val paired = accessory != null
    val renderer = remember(paired) { if (paired) CouiFloatingRenderer.pair() else CouiFloatingRenderer.standalone() }
    val orb = remember { GlassBarAccessory() }
    val density = LocalDensity.current
    val contour = LocalCouiContourGlowEnabled.current
    val material = remember(dark, lightColor, themeTint, density) { navigationMaterial(dark, lightColor, themeTint, density) }
    val shadow = remember(density, lightColor, dark, contour) { navigationShadow(dark, lightColor, density, contour) }
    val contentLayer = rememberGraphicsLayer()
    val orbLayer = rememberGraphicsLayer()
    val menuMotion = rememberCouiTouchMotion(true)
    val menuPress = rememberCouiPressMotion()
    var rowCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var menuBounds by remember { mutableStateOf(Rect.Zero) }
    val bottomMargin = if (WindowInsets.tappableElement.getBottom(density) > 0) 0.dp else 8.dp
    // 附件主体：贴着胶囊右边、和胶囊等高的一个圆。位置不跟胶囊的跟手位移走，胶囊被拖过来时两块会自己融上
    fun orbSurface(): CouiFloatingSurface {
        val left = menuBounds.right + with(density) { AccessoryGap.toPx() - orb.pull() * AccessoryPull.toPx() }
        val scale = orb.scale()
        return CouiFloatingSurface(Rect(left, menuBounds.top, left + menuBounds.height, menuBounds.bottom),
            scale, scale, cornerWeight = 2f, alpha = orb.alpha())
    }
    val surfaces = if (paired) {
        Modifier.couiFloatingPair(
            backdrop, renderer,
            listOf(material, remember(material) { material.round() }),
            listOf(shadow, remember(shadow) { shadow.copy(smoothCorner = false) }),
            listOf(capsuleShape, CouiFabDefaults.circleShape),
            listOf(contentLayer, orbLayer), contour,
        ) { listOf(surface(menuBounds, menuMotion, menuPress), orbSurface()) }
    } else {
        Modifier.couiFloatingSurface(backdrop, renderer, material, shadow, capsuleShape, contentLayer, contour) {
            surface(menuBounds, menuMotion, menuPress)
        }
    }
    Box(
        modifier = modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.tappableElement.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 16.dp + bottomMargin),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val menuWidth = if (paired) maxWidth - 56.dp - AccessoryGap else maxWidth
            Row(
                modifier = Modifier.fillMaxWidth().height(56.dp)
                    .onGloballyPositioned { rowCoordinates = it }
                    .then(surfaces),
                horizontalArrangement = Arrangement.spacedBy(AccessoryGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FloatingNode(
                    width = menuWidth, motion = menuMotion, press = menuPress, dark = dark,
                    shape = capsuleShape,
                    lightColor = lightColor,
                    contentLayer = contentLayer,
                    onBounds = { node -> rowCoordinates?.let { menuBounds = it.localBoundingBoxOf(node, false) } },
                ) {
                    NavigationItems(
                        itemCount, selectedIndex, dark, itemContent, onSelection,
                        isCancelled = { it.isCouiTouchCancelled() },
                        feedback = { couiNavigationFeedback(dark, it) },
                    )
                }
                // 附件主体的占位：内容层是空的（内容盖在外面，不裁进圆里），录一次空层给管线用
                if (paired) Spacer(Modifier.size(56.dp).drawWithContent { orbLayer.record { } })
            }
            if (accessory != null) {
                Box(
                    Modifier.align(Alignment.CenterEnd).size(56.dp).graphicsLayer {
                        translationX = -orb.pull() * AccessoryPull.toPx()
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    CompositionLocalProvider(LocalGlassBarAccessory provides orb) { accessory() }
                }
            }
        }
    }
}

/**
 * 和底栏附件同一块玻璃的独立圆，没有胶囊可融的地方用（子页上的悬浮小岱球）。
 * [backdrop] 是它底下那层页面的采样源；怎么动照旧由 [body] 说。
 */
@Composable
fun CouiGlassOrb(backdrop: CouiBackdrop, body: GlassBarAccessory, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalCouiDarkTheme provides LocalIsDarkTheme.current) {
        val dark = CouiTheme.isDark
        val themeTint = CouiTheme.materialTintFor(dark)
        val density = LocalDensity.current
        val contour = LocalCouiContourGlowEnabled.current
        val material = remember(dark, themeTint, density) { navigationMaterial(dark, Color.White, themeTint, density).round() }
        val shadow = remember(dark, density, contour) { navigationShadow(dark, Color.White, density, contour).copy(smoothCorner = false) }
        val renderer = remember { CouiFloatingRenderer.standalone() }
        val layer = rememberGraphicsLayer()
        var bounds by remember { mutableStateOf(Size.Zero) }
        Box(
            modifier.onSizeChanged { bounds = it.toSize() }
                // 只画玻璃前景，不回填采样到的背景：转场中球底下是两页叠着，回填的那一块矩形和真实画面对不上
                .couiFloatingSurface(backdrop, renderer, material, shadow, CouiFabDefaults.circleShape, layer, contour,
                    foregroundComposition = true) {
                    val scale = body.scale()
                    CouiFloatingSurface(Rect(Offset.Zero, bounds), scale, scale, cornerWeight = 2f, alpha = body.alpha())
                }
                .drawWithContent { layer.record { } },
        )
    }
}

/** 底栏那块玻璃的材质；圆形主体再套一层 [round]。 */
private fun navigationMaterial(dark: Boolean, lightColor: Color, themeTint: Color, density: Density) = CouiFloatingMaterial(
    firstColor = if (dark) Color(0x80666666) else Color(0xA3666666),
    firstBlendMode = if (dark) BlendMode.OVERLAY else BlendMode.COLOR_DODGE,
    secondColor = if (dark) Color(0xB3262626) else Color(0x80F0F0F0),
    edgeAlpha = if (dark) 0.8f else 0.25f,
    innerGlowAlpha = if (dark) 0.03f else 0.1f,
    lightColor = lightColor,
    themeTint = themeTint,
    index = 1,
    extension = with(density) { 4.dp.roundToPx() },
)

/** 同一种材质用在圆上：边缘光按圆形算，融球里排第二个。 */
private fun CouiFloatingMaterial.round() = copy(index = 2, strokeType = 2, edgeWidthDp = 1.9f)

/** 与 COUI NavigationBar 菜单主体（shadows[1]）逐参数一致。 */
private fun navigationShadow(dark: Boolean, lightColor: Color, density: Density, contour: Boolean): CouiFloatingShadow {
    fun pixelOffset(dp: Float): Float = (dp * density.density).toInt().toFloat()
    fun pixelSize(dp: Float): Float {
        val px = dp * density.density
        return (if (px >= 0f) px + 0.5f else px - 0.5f).toInt().toFloat()
    }
    return CouiFloatingShadow(
        elevation = pixelSize(if (contour) 24f else 350f),
        color = when {
            contour -> Color(0x2D000000)
            dark -> Color(0x78000000)
            else -> Color(0x28000000)
        },
        lightY = pixelSize(if (contour) -320f else -160f),
        lightZ = if (contour) 0f else pixelSize(10000f),
        lightRadius = pixelSize(if (contour) 1600f else 2000f),
        causticColor = lightColor.copy(alpha = 0x42 / 255f),
        layout = Rect(0f, 0f, 0f, pixelOffset(4.9f)),
        sdf = pixelOffset(10.4f),
        smoothCorner = true,
    )
}

/** 单主体节点：跟手形变 + 按压弹簧 + 高光，内容录进 contentLayer 后由材质合成。 */
@Composable
private fun FloatingNode(
    width: Dp,
    motion: CouiTouchMotion,
    press: CouiPressMotion,
    dark: Boolean,
    shape: Shape,
    contentLayer: GraphicsLayer,
    lightColor: Color,
    onBounds: (LayoutCoordinates) -> Unit,
    content: @Composable () -> Unit,
) {
    val (lightInput, drawLight) = rememberCouiSpotlight(
        interactive = true,
        preset = SpotlightPreset.OpaqueSmall2,
        dark = dark,
        color = lightColor,
    )
    Box(Modifier.width(width).height(56.dp).onGloballyPositioned(onBounds)) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                translationX = motion.translationX.value
                translationY = motion.translationY.value
                scaleX = motion.scaleX.value + press.scale.value - 1f
                scaleY = motion.scaleY.value + press.scale.value - 1f
            }.couiTouchMotion(motion, true, cancelOnConsumedMove = false, consumeDrag = true)
                .couiPressMotion(press, true).then(lightInput)
                .drawWithContent {
                    contentLayer.record { this@drawWithContent.drawContent() }
                }.clip(shape)
                .drawBehind { drawLight?.invoke(this) },
        ) { content() }
    }
}

private fun surface(
    bounds: Rect, motion: CouiTouchMotion, press: CouiPressMotion,
): CouiFloatingSurface = CouiFloatingSurface(
    bounds.translate(Offset(motion.translationX.value, motion.translationY.value)),
    motion.scaleX.value + press.scale.value - 1f,
    motion.scaleY.value + press.scale.value - 1f,
    1f,
)
