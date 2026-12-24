package com.xjtu.toolbox.agent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.xjtu.toolbox.agent.bot.BOT_COLORS
import com.xjtu.toolbox.agent.bot.DEFAULT_COLOR_ID
import com.xjtu.toolbox.agent.bot.DEFAULT_SHAPE_ID
import com.xjtu.toolbox.agent.bot.botColorById
import com.xjtu.toolbox.agent.bot.botShapeById
import com.xjtu.toolbox.agent.bot.cast.CastCharacter
import com.xjtu.toolbox.agent.bot.cast.castById
import com.xjtu.toolbox.agent.bot.cast.defaultPersona
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.ui.skin.AppSkins
import com.xjtu.toolbox.util.singletonState
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 经典屁岱（云朵）的角色 id；其余角色见 [com.xjtu.toolbox.agent.bot.cast.CAST]。 */
const val CLASSIC_ID = "classic"

/**
 * 屁岱形象（角色 + 经典屁岱的形状与颜色）的全局入口。
 *
 * 用 [mutableStateOf] 是为了让底栏能直接跟着设置页的选择重组：底栏常驻，设置页改一下
 * 就要立刻在底栏看到，而不是等下次冷启动。
 *
 * 与账号数据分开存（不挂 [com.xjtu.toolbox.account.AccountContext]）：这是**设备级**的
 * 外观偏好，不是某个学号的业务数据。跟着账号走会让切账号时形象莫名重置。
 */
object PidaiAppearanceHost {
    private var chosenId by singletonState { mutableStateOf(CLASSIC_ID) }

    /** 用着哪个主题时，用户没要它自带的小岱、换回了自己选的；空串 = 没有。换别的主题不受影响。 */
    private var keptIn by singletonState { mutableStateOf("") }

    /** 此刻画的是谁：主题自带角色的优先，除非用户在这个主题里又自己挑过。不用主题了就回到原来选的。 */
    val characterId: String
        get() = AppSkins.current?.takeIf { it.id != keptIn }?.pidai?.takeIf { castById(it) != null } ?: chosenId
    var shapeId by singletonState { mutableStateOf(DEFAULT_SHAPE_ID) }
    var colorId by singletonState { mutableStateOf(DEFAULT_COLOR_ID) }

    /**
     * 朴素图标：不播动画、没有装饰，只显示一个静态图标。[PidaiNavButton] 自己读这个
     * 状态（不是走参数），这样底栏、侧栏两处调用都不用改就能自动生效。
     */
    val plain: Boolean get() = plainIcon
    private var plainIcon by singletonState { mutableStateOf(false) }

    /** 当前角色；null = 经典屁岱。 */
    val cast: CastCharacter? get() = castById(characterId)

    /** 从磁盘读一次并写入 host。幂等。 */
    fun load() {
        val saved = PidaiAppearanceStore().load()
        chosenId = saved.character
        keptIn = saved.keptIn
        shapeId = saved.shape
        colorId = saved.color
        plainIcon = saved.plain
    }

    /** 选择之后立即落盘 + 更新 host。 */
    fun set(character: String? = null, shape: String? = null, color: String? = null) {
        if (character != null) {
            val skin = AppSkins.current
            // 挑的就是主题自带的那只：跟着主题走，不动原来选的
            if (skin?.pidai == character) keptIn = "" else {
                chosenId = character
                if (skin?.pidai != null) keptIn = skin.id
            }
        }
        if (shape != null) shapeId = shape
        if (color != null) colorId = color
        PidaiAppearanceStore().save(chosenId, shapeId, colorId, plain, keptIn)
    }

    /**
     * 角色提示词（#423）：[characterId] 角色的说话口吻。用户改过的按角色另存，没改过用角色的默认口吻；
     * 经典屁岱默认为空。存的是空串也算改过（用户就是不要口吻）。
     */
    fun persona(character: String = characterId): String =
        PidaiAppearanceStore().persona(character) ?: castById(character)?.defaultPersona.orEmpty()

    fun setPersona(character: String, text: String) =
        PidaiAppearanceStore().savePersona(character, text.trim())

    /** 恢复默认：删掉另存的，回到角色默认口吻。 */
    fun resetPersona(character: String) = PidaiAppearanceStore().savePersona(character, null)

    /** 「朴素图标」开关：角色仍然保留在存档里，只是暂时不画。 */
    fun setPlain(value: Boolean) {
        plainIcon = value
        PidaiAppearanceStore().save(chosenId, shapeId, colorId, value, keptIn)
    }
}

/** 形象偏好的落盘。设备级，与账号无关。 */
internal class PidaiAppearanceStore(private val prefs: KeyValueStore = keyValueStore("pidai_appearance")) {

    /**
     * 读出形象，非法/失踪的值一律回落到默认，免得旧版残留把底栏搞成空白。
     * [plain] 旧版本存档里没有这个字段，默认 false，老用户升级上来不会突然变成朴素图标。
     */
    data class Saved(val character: String, val shape: String, val color: String, val plain: Boolean = false, val keptIn: String = "")

    fun load(): Saved {
        // 已下线的皮肤包留下的选中记录
        if (prefs.contains("skin")) prefs.remove("skin")
        val character = prefs.getString("character")
            ?.takeIf { it == CLASSIC_ID || castById(it) != null }
            ?: CLASSIC_ID
        val shape = prefs.getString("shape")
            ?.takeIf { botShapeById(it) != null }
            ?: DEFAULT_SHAPE_ID
        val color = prefs.getString("color")
            ?.takeIf { id -> BOT_COLORS.any { it.id == id } }
            ?: DEFAULT_COLOR_ID
        return Saved(character, shape, color, prefs.getBoolean("plain", false), prefs.getString("kept_in").orEmpty())
    }

    fun save(character: String, shape: String, color: String, plain: Boolean, keptIn: String) {
        prefs.putString("character", character)
        prefs.putString("shape", shape)
        prefs.putString("color", color)
        prefs.putBoolean("plain", plain)
        prefs.putString("kept_in", keptIn)
    }

    /** 用户改过的角色提示词；没改过为 null。 */
    fun persona(character: String): String? = prefs.getString("persona_$character")

    /** [text] 为 null 时删掉，回到默认。 */
    fun savePersona(character: String, text: String?) = prefs.putString("persona_$character", text)
}

data class PidaiNavStyle(
    /** null = 经典屁岱。 */
    val cast: CastCharacter?,
    /** 经典屁岱的身体墨色；新角色自带配色，用不到。 */
    val ink: Color,
    /** 经典屁岱的形状轮廓；新角色用不到。 */
    val shape: DoubleArray? = null,
)

/**
 * 底栏渲染需要的形象参数：角色 + 经典屁岱的形状与墨色。
 *
 * 墨色在「跟随主题」时取 `onSurface`（底栏前景），深色底栏上仍然可见；用户选了具体
 * 颜色才用那个色值。这个取舍是必须的——写死一个墨色在深色模式会直接看不见。
 */
@Composable
fun pidaiNavAppearance(): PidaiNavStyle {
    val color = botColorById(PidaiAppearanceHost.colorId)?.argb
        ?.let { Color(it) }
        ?: MiuixTheme.colorScheme.onSurface
    return PidaiNavStyle(PidaiAppearanceHost.cast, color, botShapeById(PidaiAppearanceHost.shapeId)?.radii)
}
