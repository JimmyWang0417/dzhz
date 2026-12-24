package com.xjtu.toolbox.nav

import com.xjtu.toolbox.inbox.InboxItem

fun InboxItem?.todoCardRouteId(): String = this?.route ?: AppRoute.Inbox.id
