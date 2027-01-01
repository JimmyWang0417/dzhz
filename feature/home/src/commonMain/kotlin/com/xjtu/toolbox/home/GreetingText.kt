package com.xjtu.toolbox.home

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.home.l10n.HomeStrings
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.effect.BlurRevealText
import io.github.dzhz.ui.theme.Editorial
import io.github.dzhz.ui.theme.TextSizes

/** 问好大字。一行放不下先缩一档，还放不下就把名字另起，名字再长也写全，不用省略号。 */
@Composable
internal fun GreetingText(greeting: String, name: String, ink: Color, modifier: Modifier = Modifier, drawn: Boolean = true) {
    val strings = HomeStrings.current
    val whole = if (name.isBlank()) greeting else strings.greetingWithName(greeting, name)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth
        fun fits(style: TextStyle) = measurer.measure(whole, style, softWrap = false, maxLines = 1).size.width <= width
        // 先量好再写：出场的字要排过版才算演完，几种写法都放进来只画一种，剩下的会一直等
        val (style, split) = remember(measurer, whole, width) {
            val large = masthead(TextSizes.Large, 38.sp)
            val small = masthead(TextSizes.Title, 28.sp)
            if (fits(large)) large to false else small to (name.isNotBlank() && !fits(small))
        }
        val line: @Composable (String) -> Unit = {
            if (drawn) BlurRevealText(it, style = style, color = ink) else Text(it, style = style, color = ink)
        }
        if (split) Column {
            line(strings.greetingLine(greeting))
            line(name)
        } else line(whole)
    }
}

private fun masthead(size: TextUnit, height: TextUnit) = Editorial.masthead.copy(fontSize = size, lineHeight = height)
