package com.xjtu.toolbox.notification

import kotlinx.datetime.LocalDate

/** Blocking JVM API. The caller selects its IO dispatcher. */
fun NoticeWatchState.poll(
    api: NotificationApi, selected: Set<NotificationSource>, today: LocalDate,
    onFailure: (NotificationSource, Throwable) -> Unit = { _, _ -> },
): NoticeWatchState.Poll? = pollPages(selected, today, onFailure) { api.getNotificationPage(it, 1) }
