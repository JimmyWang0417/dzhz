package com.xjtu.toolbox.notification

import kotlinx.datetime.LocalDate

/** 逐个来源取第一页，和上次比出新通知。 */
suspend fun NoticeWatchState.poll(
    api: NotificationApi, selected: Set<NotificationSource>, today: LocalDate,
    onFailure: (NotificationSource, Throwable) -> Unit = { _, _ -> },
): NoticeWatchState.Poll? = pollPages(selected, today, onFailure) { api.getNotificationPage(it, 1) }
