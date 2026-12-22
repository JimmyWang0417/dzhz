package com.xjtu.toolbox.agent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.xjtu.toolbox.agent.bot.DEFAULT_COLOR_ID
import com.xjtu.toolbox.agent.bot.DEFAULT_SHAPE_ID
import com.xjtu.toolbox.agent.bot.botColorById
import com.xjtu.toolbox.agent.bot.botShapeById
import com.xjtu.toolbox.agent.bot.cast.CastCharacter
import com.xjtu.toolbox.agent.bot.cast.castById
import com.xjtu.toolbox.agent.bot.cast.defaultPersona
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.singletonState
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 经典屁岱（云朵）的角色 id；其余角色见 [com.xjtu.toolbox.agent.bot.cast.CAST]。 */
const val CLASSIC_ID = "classic"

const val PIDAI_APPEARANCE_STORE = "pidai_appearance"

data class PidaiAppearance(
    val character: String = CLASSIC_ID,
    val shape: String = DEFAULT_SHAPE_ID,
    val color: String = DEFAULT_COLOR_ID,
    val plain: Boolean = false,
) {
    fun normalized() = copy(
        character = character.takeIf { it == CLASSIC_ID || castById(it) != null } ?: CLASSIC_ID,
        shape = botShapeById(shape)?.id ?: DEFAULT_SHAPE_ID,
        color = botColorById(color)?.id ?: DEFAULT_COLOR_ID,
    )
}

/** 外观和各角色的口吻是设备级偏好。空串表示明确关闭口吻，null 才恢复角色默认值。 */
interface PidaiAppearanceStorage {
    fun load(): PidaiAppearance
    fun save(appearance: PidaiAppearance)
    fun persona(character: String): String?
    fun savePersona(character: String, text: String?)
}

internal class KvPidaiAppearance(
    private val open: () -> KeyValueStore = { keyValueStore(PIDAI_APPEARANCE_STORE) },
) : PidaiAppearanceStorage {
    private val prefs by lazy(open)

    override fun load() = PidaiAppearance(
        prefs.getString("character") ?: CLASSIC_ID,
        prefs.getString("shape") ?: DEFAULT_SHAPE_ID,
        prefs.getString("color") ?: DEFAULT_COLOR_ID,
        prefs.getBoolean("plain", false),
    )

    override fun save(appearance: PidaiAppearance) {
        prefs.putString("character", appearance.character)
        prefs.putString("shape", appearance.shape)
        prefs.putString("color", appearance.color)
        prefs.putBoolean("plain", appearance.plain)
    }

    override fun persona(character: String) = prefs.getString("persona_$character")
    override fun savePersona(character: String, text: String?) = prefs.putString("persona_$character", text)
}

/** 切换账号不改变形象。一次更新完整快照，底栏与设置页同步观察。 */
open class PidaiAppearanceState internal constructor(private var storage: PidaiAppearanceStorage) {
    private var appearance by singletonState { mutableStateOf(PidaiAppearance()) }

    val characterId get() = appearance.character
    val shapeId get() = appearance.shape
    val colorId get() = appearance.color
    val plain get() = appearance.plain
    val cast: CastCharacter? get() = castById(characterId)

    fun load() = load(storage)

    fun load(source: PidaiAppearanceStorage) {
        val saved = source.load().normalized()
        storage = source
        appearance = saved
    }

    fun set(
        character: String? = null,
        shape: String? = null,
        color: String? = null,
        source: PidaiAppearanceStorage = storage,
    ) {
        update(PidaiAppearance(character ?: characterId, shape ?: shapeId, color ?: colorId, plain).normalized(), source)
    }

    fun setPlain(value: Boolean, source: PidaiAppearanceStorage = storage) =
        update(appearance.copy(plain = value), source)

    private fun update(value: PidaiAppearance, source: PidaiAppearanceStorage) {
        source.save(value)
        appearance = value
    }

    fun persona(character: String = characterId, source: PidaiAppearanceStorage = storage): String =
        source.persona(character) ?: castById(character)?.defaultPersona.orEmpty()

    fun setPersona(character: String, text: String, source: PidaiAppearanceStorage = storage) =
        source.savePersona(character, text.trim())

    fun resetPersona(character: String, source: PidaiAppearanceStorage = storage) =
        source.savePersona(character, null)
}

object PidaiAppearanceHost : PidaiAppearanceState(KvPidaiAppearance())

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
