package com.xjtu.toolbox.home

import com.xjtu.toolbox.home.l10n.HomeStrings

/** 账号在等短信验证、后台没有替用户登录时的卡片：旧数据照常显示，小字说明要点开验证。 */
fun verificationHomeStat(cached: HomeStat?): HomeStat {
    val strings = HomeStrings.current
    return cached?.copy(detail = strings.verificationNeededDetail, dueAt = null)
        ?: HomeStat(strings.verificationNeededTitle, strings.verificationNeededDetail)
}
