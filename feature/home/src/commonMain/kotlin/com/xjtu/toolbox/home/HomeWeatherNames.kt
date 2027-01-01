package com.xjtu.toolbox.home

import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.weather.WeatherReading
import kotlin.math.roundToInt

/** 界面上的天气名，认不出的代码是 null。给小岱和插件的说法在 `weatherDescription`，一直是中文。 */
internal fun weatherName(code: Int): String? = with(HomeStrings.current) {
    when (code) {
        0 -> weatherClear
        1 -> weatherMostlyClear
        2 -> weatherPartlyCloudy
        3 -> weatherOvercast
        45, 48 -> weatherFog
        51 -> weatherLightDrizzle
        53 -> weatherDrizzle
        55 -> weatherHeavyDrizzle
        56, 57 -> weatherFreezingDrizzle
        61 -> weatherLightRain
        63 -> weatherRain
        65 -> weatherHeavyRain
        66, 67 -> weatherFreezingRain
        71 -> weatherLightSnow
        73 -> weatherSnow
        75 -> weatherHeavySnow
        77 -> weatherSnowGrains
        80, 81, 82 -> weatherShowers
        85, 86 -> weatherSnowShowers
        95 -> weatherThunderstorm
        96, 99 -> weatherThunderstormHail
        else -> null
    }
}

internal val WeatherReading.shownLabel: String? get() = weatherName(code)?.let { "$it ${temperature.roundToInt()}°" }
