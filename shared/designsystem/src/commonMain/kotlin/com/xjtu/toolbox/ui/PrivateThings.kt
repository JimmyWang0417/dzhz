package com.xjtu.toolbox.ui

import io.github.dzhz.ui.effect.PrivacyKind

/** 盒子里要遮的两类内容，设置里各有一个开关，默认都关。括号里是存档的键，不能改。 */
object PrivateThings {
    /** 手机号、证件号、学号卡号。 */
    val Identity = PrivacyKind("identity")

    /** 校园卡余额和成绩。 */
    val Amounts = PrivacyKind("amounts")
}
