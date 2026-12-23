package com.xjtu.toolbox.ui.skin

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.util.singletonState

/**
 * 一套主题。只有数据，没有代码：动作、排版归 App，长相归作者。
 * 除了两档颜色，哪一项没给就用 App 原来的样子，半成品也能跑。
 */
@Immutable
class AppSkin(
    val id: String,
    val name: String,
    val light: SkinSeed,
    val dark: SkinSeed,
    val hero: SkinHero? = null,
    /** 铺在每一页底下的整屏背景；用户自己选了壁纸时让位。 */
    val wallpaper: SkinWallpaper? = null,
    /** 功能与底栏图标，键是 `AppRoute.id`（不带参数）或底栏的 `HOME`、`PIDAI`、`PROFILE`。 */
    val icons: Map<String, ImageVector> = emptyMap(),
    /** 首页卡片上图标的颜色，按「教务、学习、生活、工具、娱乐」五类取。 */
    val tiles: SkinTiles? = null,
    /** 首页每张功能卡的画面，键同 [icons]；没画到的卡用细边白卡加图标。 */
    val scenes: Map<String, SkinScene> = emptyMap(),
    val card: SkinCard = SkinCard(),
    /** 长在选中的底栏格子、正在输入的搜索框上沿的小东西（猫耳朵）。底边贴着上沿。 */
    val perch: SkinArt? = null,
    val loader: SkinLoader? = null,
    val empty: SkinArt? = null,
    /** 进度条走到哪儿，它就站在哪儿。 */
    val progressTip: SkinArt? = null,
    val switchThumb: SkinThumb? = null,
    /** 主题自带的小岱是哪个角色（`CastCharacter.id`）；null = 用户选的那个。 */
    val pidai: String? = null,
) {
    fun tone(dark: Boolean, accent: Color? = null): SkinTone {
        val seed = if (dark) this.dark else light
        return deriveSkinTone(accent ?: seed.accent, seed.background, dark)
    }
}

/** 作者给的两个颜色，明暗各一对。 */
@Immutable
class SkinSeed(val accent: Color, val background: Color)

/**
 * 头图：从上到下的渐变底，可选一层平铺小图案，再加一个主体。
 * 主体站在大卡上沿、问好右边那块空位里（那里没有字），[sink] 是它埋进大卡后面多深。
 */
@Immutable
class SkinHero(
    val sky: List<Color>,
    val skyDark: List<Color>,
    val subject: SkinArt,
    val subjectDark: SkinArt = subject,
    val subjectWidth: Dp,
    /** 主体中线离屏幕右边多远。 */
    val subjectEnd: Dp,
    val sink: Dp,
    val pattern: SkinPattern? = null,
    val patternDark: SkinPattern? = pattern,
)

/**
 * 整屏背景：从上到下的渐变，一层散开的小图案，再加贴着屏幕上下沿的景。钉在屏幕上，不跟着内容滚。
 * 正文直接压在它上面，所以要画得淡；[layers] 里 [LayerEdge.FLOOR] 贴屏幕底、[LayerEdge.TOP] 贴屏幕顶，
 * 白天的云、夜里的月亮用 [SkinLayer.night] 分。深色档由 App 往底色里收，不用另画。
 */
@Immutable
class SkinWallpaper(
    val sky: List<Color>,
    val skyDark: List<Color>,
    val pattern: SkinPattern? = null,
    val patternDark: SkinPattern? = pattern,
    val layers: List<SkinLayer> = emptyList(),
)

/** 错开排列的小图案。 */
@Immutable
class SkinPattern(val art: SkinArt, val size: Dp, val gapX: Dp, val gapY: Dp)

/** 首页卡片：实底、细边、完整露出的图标，不再铺渐变水印。 */
@Immutable
class SkinTiles(val light: List<Color>, val dark: List<Color>)

@Immutable
class SkinCard(val outlineWidth: Dp = 0.dp, val chipRadius: Dp = 16.dp)

/** 加载动画：一张不动的图，加一张绕 [center]（图内坐标）滚动的图。 */
@Immutable
class SkinLoader(val still: SkinArt, val spin: SkinArt, val center: Offset, val spinWidth: Float, val travel: Float)

/** 开关滑块上的图案，开和关各一张；开关状态本身靠轨道颜色分。 */
@Immutable
class SkinThumb(val on: SkinArt, val off: SkinArt)

/** 内置主题与当前选中的那一套。 */
object AppSkins {
    val all: List<AppSkin> by lazy { listOf(CatSkin) }

    var current: AppSkin? by singletonState { mutableStateOf(find(SettingsStore().skinId)) }
        private set

    /** [route] 是 `AppRoute.id`，带的参数不算；主题没画到就是 null，用原来的图标。 */
    fun icon(route: String): ImageVector? = current?.icons?.get(keyOf(route))

    fun scene(route: String): SkinScene? = current?.scenes?.get(keyOf(route))

    /** 网站导航在目录里是一个打开网址的浏览器入口，单独给它一个名字。 */
    private fun keyOf(route: String): String =
        if (route.startsWith("browser") && "xjtu-links" in route) "xjtu_links" else route.substringBefore('?')

    /** 没选主题（空串）时不碰 [all]：不然没用主题的人启动时也要把每套主题都建出来。 */
    fun find(id: String): AppSkin? = if (id.isEmpty()) null else all.firstOrNull { it.id == id }

    /** 选主题；null = 回到 App 原来的样子。头图跟着主题走，直到用户自己再挑一张。 */
    fun select(skin: AppSkin?) {
        SettingsStore().apply {
            skinId = skin?.id.orEmpty()
            skinHero = skin?.hero != null
        }
        current = skin
        com.xjtu.toolbox.ui.components.HeroAppearanceRevision.bump()
    }
}
