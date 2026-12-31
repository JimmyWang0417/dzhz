package com.xjtu.toolbox.inbox

import com.xjtu.toolbox.notice.l10n.NoticeStrings
import com.xjtu.toolbox.notice.l10n.localizedName
import com.xjtu.toolbox.notification.NotificationSource
import com.xjtu.toolbox.notification.noticeShortTitle
import kotlinx.datetime.LocalDate

/**
 * 消息列表里显示的标题：学校通知和学校推来的消息用短标题，和首页卡片同一套规则；其余原样。
 *
 * 只管显示。存的、折叠同类、点开看的和交给小岱的都是原标题。
 */
internal fun InboxItem.listTitle(today: LocalDate): String {
    if (category != InboxCategories.NOTICE && !InboxCategories.isSchool(category)) return title
    val strings = NoticeStrings.current
    // 收进来时存的是当时界面语言的来源名
    val from = NotificationSource.entries.firstOrNull { it.displayName == source || it.localizedName(strings) == source }
    return noticeShortTitle(title, today, source = from)
}
