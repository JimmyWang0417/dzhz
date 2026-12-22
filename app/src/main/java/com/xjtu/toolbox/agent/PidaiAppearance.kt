@file:JvmName("AndroidPidaiAppearanceKt")

package com.xjtu.toolbox.agent

import android.content.Context
import java.io.File

/** 首帧前绑定原来的 SharedPreferences，后续共享面板沿用同一个后端。 */
fun PidaiAppearanceHost.load(context: Context) = load(PidaiAppearanceStore(context))

fun PidaiAppearanceHost.set(context: Context, character: String? = null, shape: String? = null, color: String? = null) =
    set(character, shape, color, PidaiAppearanceStore(context))

fun PidaiAppearanceHost.setPlain(context: Context, value: Boolean) = setPlain(value, PidaiAppearanceStore(context))

fun PidaiAppearanceHost.persona(context: Context, character: String = characterId) = persona(character, PidaiAppearanceStore(context))

fun PidaiAppearanceHost.setPersona(context: Context, character: String, text: String) =
    setPersona(character, text, PidaiAppearanceStore(context))

fun PidaiAppearanceHost.resetPersona(context: Context, character: String) = resetPersona(character, PidaiAppearanceStore(context))

class PidaiAppearanceStore(context: Context) : PidaiAppearanceStorage {
    private val appContext = context.applicationContext
    private val prefs get() = appContext.getSharedPreferences(PIDAI_APPEARANCE_STORE, Context.MODE_PRIVATE)

    override fun load(): PidaiAppearance {
        purgeLegacy()
        return PidaiAppearance(
            prefs.getString("character", null).orEmpty(),
            prefs.getString("shape", null).orEmpty(),
            prefs.getString("color", null).orEmpty(),
            prefs.getBoolean("plain", false),
        ).normalized()
    }

    override fun save(appearance: PidaiAppearance) {
        prefs.edit().putString("character", appearance.character).putString("shape", appearance.shape)
            .putString("color", appearance.color).putBoolean("plain", appearance.plain).apply()
    }

    /** 用户改过的角色提示词；没改过为 null。 */
    override fun persona(character: String): String? =
        prefs.takeIf { it.contains("persona_$character") }?.getString("persona_$character", "")

    /** [text] 为 null 时删掉，回到默认。 */
    override fun savePersona(character: String, text: String?) {
        prefs.edit().apply { if (text == null) remove("persona_$character") else putString("persona_$character", text) }.apply()
    }

    /** 清掉已下线功能的残留：外部导入的皮肤包与选中记录。 */
    private fun purgeLegacy() {
        if (prefs.contains("skin")) prefs.edit().remove("skin").apply()
        File(appContext.filesDir, "pidai_skins").takeIf { it.exists() }?.deleteRecursively()
    }
}
