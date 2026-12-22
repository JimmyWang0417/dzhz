package com.xjtu.toolbox.notification

import com.xjtu.toolbox.nav.AppRoute

/** Tracks whether the visible LMS route has resolved its initial destination for one account. */
class LmsNoticeAckState {
    private var resolved: Pair<AppRoute.Lms, String>? = null

    fun markResolved(route: AppRoute.Lms, owner: String) {
        resolved = route to owner
    }

    fun retainOnly(route: AppRoute?, owner: String?) {
        val current = resolved ?: return
        if (current.first != route || current.second != owner) resolved = null
    }

    fun isResolved(route: AppRoute.Lms, owner: String): Boolean = resolved == (route to owner)
}
