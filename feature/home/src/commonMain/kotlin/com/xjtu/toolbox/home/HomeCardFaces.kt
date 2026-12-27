package com.xjtu.toolbox.home

import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.cardSource
import com.xjtu.toolbox.ui.skin.AppSkins
import io.github.dzhz.ui.board.CardFace
import io.github.dzhz.ui.board.CardLine
import io.github.dzhz.ui.board.CardTone

/** 一个功能入口换成卡片板上的卡面。 */
internal fun HomeServiceRow.toFace(): CardFace {
    // 「课程 · 截止时间」：放不下时截课程名，截止时间总要看全
    val cut = if (key in TITLED_TILES) statDetail.orEmpty().lastIndexOf(" · ") else -1
    return CardFace(
        key = key, icon = icon, title = title, subtitle = subtitle,
        colors = homeCardColors(key, color),
        onClick = onClick,
        onOpenFrom = onSeamlessClick?.let { open -> { zoom -> zoom.cardSource()?.let(open) ?: onClick() } },
        stat = stat,
        statDetail = if (cut > 0) statDetail?.substring(0, cut) else statDetail,
        statDetailEnd = if (cut > 0) statDetail?.substring(cut) else null,
        tone = when (tone) {
            HomeTone.NORMAL -> CardTone.NORMAL
            HomeTone.ACCENT -> CardTone.ACCENT
            HomeTone.ALERT -> CardTone.ALERT
            HomeTone.MUTED -> CardTone.MUTED
        },
        lines = lines.map { CardLine(it.text, it.link, it.detail, it.badge) },
        onLink = onLink,
        heroIsTitle = heroIsTitle,
        sentence = key in LIST_TILES,
        scene = AppSkins.scene(key),
    )
}

/**
 * 状态天生是一句话、不适合当大字数字排的功能（空教室「今日暂无空教室」、通知「3 条未读」）。
 *
 * 名单与「小组件模式」那一套保持一致；用路由 id 而不是字符串字面量，改名时会一起变。
 */
internal val LIST_TILES = setOf(
    AppRoute.Lms().id,
    AppRoute.Community.id,
    AppRoute.Games.id,
    AppRoute.Agent.id,
    AppRoute.Notification.id,
    AppRoute.YellowPage.id,
)

/** 大字是一条标题、说明写它属于谁和什么时候截止的功能。 */
internal val TITLED_TILES = setOf(AppRoute.Lms().id)
