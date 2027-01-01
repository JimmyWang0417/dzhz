package com.xjtu.toolbox.ui.skin

import io.github.dzhz.ui.skin.AppSkin
import io.github.dzhz.ui.skin.SkinScene
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import com.xjtu.toolbox.home.Greeting
import com.xjtu.toolbox.home.GreetingPeriod
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.util.singletonState
import kotlinx.datetime.LocalTime

/** 盒子的一套主题：[look] 是组件库认的长相，其余是盒子自己的话和小岱。 */
@Immutable
class BoxSkin(
    val look: AppSkin,
    /** 主题自带的小岱是哪个角色（`CastCharacter.id`）；null = 用户选的那个。 */
    val pidai: String? = null,
    val copy: SkinCopy = SkinCopy(),
    val fonts: SkinFonts = SkinFonts(),
) {
    val id: String get() = look.id
    val name: String get() = if (id == "cat") CommonStrings.current.skinCatName else look.name
}

/**
 * 主题能换的几句话，都是闲话性质的；报错、考试、缴费这些要准确，不给换。没写的用盒子原来的。
 * [greeting] 的键见 [GreetingPeriod.key]，[chatter] 混进小岱平时冒的闲话里。
 */
@Immutable
class SkinCopy(
    /** 日程里没课的那天，标题下面的一行。 */
    val freeDay: String? = null,
    val greeting: Map<String, String> = emptyMap(),
    val chatter: List<String> = emptyList(),
)

/** 主题自带的字体（包内路径）。**还没接上**：先把格式定下来，没有地方会用它。 */
@Immutable
class SkinFonts(val text: String? = null, val title: String? = null, val number: String? = null)

/** 内置主题与当前选中的那一套。 */
object AppSkins {
    val all: List<BoxSkin> by lazy { listOf(readTheme(CatThemeJson, thorough = false)) }

    var current: BoxSkin? by singletonState { mutableStateOf(find(SettingsStore().skinId)) }
        private set

    /** 功能与底栏图标，键是 `AppRoute.id`（带的参数不算）或底栏的 `HOME`、`PIDAI`、`PROFILE`；主题没画到就是 null。 */
    fun icon(route: String): ImageVector? = current?.look?.icons?.get(keyOf(route))

    /** 按时刻打招呼，主题改了这一句就用主题的。 */
    fun greeting(time: LocalTime = Greeting.now()): String = Greeting.period(time).let { current?.copy?.greeting?.get(it.key) ?: words(it) }

    private fun words(period: GreetingPeriod): String = with(CommonStrings.current) {
        when (period) {
            GreetingPeriod.LATE_NIGHT -> greetingLateNight
            GreetingPeriod.DAWN -> greetingDawn
            GreetingPeriod.MORNING -> greetingMorning
            GreetingPeriod.FORENOON -> greetingForenoon
            GreetingPeriod.NOON -> greetingNoon
            GreetingPeriod.SIESTA -> greetingSiesta
            GreetingPeriod.AFTERNOON -> greetingAfternoon
            GreetingPeriod.EVENING -> greetingEvening
            GreetingPeriod.NIGHT -> greetingNight
        }
    }

    fun scene(route: String): SkinScene? = current?.look?.scenes?.get(keyOf(route))

    /** 网站导航在目录里是一个打开网址的浏览器入口，单独给它一个名字。 */
    private fun keyOf(route: String): String =
        if (route.startsWith("browser") && "xjtu-links" in route) "xjtu_links" else route.substringBefore('?')

    /** 没选主题（空串）时不碰 [all]：不然没用主题的人启动时也要把每套主题都建出来。 */
    fun find(id: String): BoxSkin? = if (id.isEmpty()) null else all.firstOrNull { it.id == id }

    /** 切换主题时暂存和恢复用户原先选的取色方式。 */
    fun applyPreference(skin: BoxSkin?, store: SettingsStore) {
        val before = current
        if (skin?.id == before?.id) return
        if (before == null) store.colorsBeforeSkin = when {
            store.customColorEnabled -> "custom"
            store.colorFromHomeWallpaper -> "wallpaper"
            store.dynamicColor -> "system"
            else -> ""
        }
        val colors = if (skin == null) store.colorsBeforeSkin else ""
        select(skin)
        store.customColorEnabled = colors == "custom"
        store.colorFromHomeWallpaper = colors == "wallpaper"
        store.dynamicColor = colors == "system" || colors == "wallpaper"
        com.xjtu.toolbox.settings.HomeLayoutRevision.bump()
    }

    /** 选主题；null = 回到 App 原来的样子。头图跟着主题走，直到用户自己再挑一张。 */
    fun select(skin: BoxSkin?) {
        SettingsStore().apply {
            skinId = skin?.id.orEmpty()
            skinHero = skin?.look?.hero != null
        }
        current = skin
        com.xjtu.toolbox.ui.components.HeroAppearanceRevision.bump()
    }
}
