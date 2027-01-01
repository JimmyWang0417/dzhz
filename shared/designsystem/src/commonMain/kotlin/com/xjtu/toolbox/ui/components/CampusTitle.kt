package com.xjtu.toolbox.ui.components

import com.xjtu.toolbox.ui.l10n.CommonStrings

/** 校区在界面上的全名；认不出的原样返回。 */
fun campusTitle(campus: String): String = with(CommonStrings.current) {
    when (campus) {
        "兴庆校区" -> campusXingqing // l10n-ignore
        "雁塔校区" -> campusYanta // l10n-ignore
        "创新港校区" -> campusIharbour // l10n-ignore
        "曲江校区" -> campusQujiang // l10n-ignore
        "苏州校区" -> campusSuzhou // l10n-ignore
        else -> campus
    }
}
