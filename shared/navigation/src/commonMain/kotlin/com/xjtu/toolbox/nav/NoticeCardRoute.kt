package com.xjtu.toolbox.nav

import com.xjtu.toolbox.notification.NoticeCard

fun NoticeCard.Entry?.noticeCardRoute(): AppRoute =
    this?.link?.let { AppRoute.Browser(it) } ?: AppRoute.Notification
