package com.xjtu.toolbox.ui

import io.github.dzhz.ui.effect.PrivacyKind
import io.github.dzhz.ui.effect.PrivacyVeilPrefs
import io.github.dzhz.ui.platform.UiStore

/** 盒子里要遮的两类内容，设置里各有一个开关，默认都关。括号里是存档的键，不能改。 */
object PrivateThings {
    /** 手机号、证件号、学号卡号。 */
    val Identity = PrivacyKind("identity")

    /** 校园卡余额和成绩。 */
    val Amounts = PrivacyKind("amounts")

    /** 「隐藏余额和成绩」开着没有。要改就改这里，不直接调 [PrivacyVeilPrefs.setHides]，否则桌面小组件不会跟着刷新。 */
    var hidesAmounts: Boolean
        get() = PrivacyVeilPrefs.hides(Amounts)
        set(value) {
            PrivacyVeilPrefs.setHides(Amounts, value)
            onHidesAmountsChanged()
        }

    /** [hidesAmounts] 改了就调；有桌面小组件的端启动时接上刷新。 */
    var onHidesAmountsChanged: () -> Unit = {}

    /**
     * 导入存档、恢复备份、同步直接改了存储之后调：本次运行里改过的开关，组件库只认内存里的值，
     * 要从存储重读才看得到新值。值没变的不写，免得凭空记下一次修改、盖掉别的设备的设置。
     */
    fun reload() {
        val store = UiStore.open("privacy_veil_prefs") // 与组件库里的名字一致
        for (kind in listOf(Identity, Amounts)) {
            val saved = store.getBoolean(kind.key, false)
            if (PrivacyVeilPrefs.hides(kind) != saved) PrivacyVeilPrefs.setHides(kind, saved)
        }
        onHidesAmountsChanged()
    }
}
