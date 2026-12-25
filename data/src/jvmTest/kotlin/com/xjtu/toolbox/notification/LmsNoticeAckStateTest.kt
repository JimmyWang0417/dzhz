package com.xjtu.toolbox.notification

import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LmsNoticeAckStateTest {
    @Test fun repeatedNoticeForTheResolvedRouteCanAcknowledgeWithoutRenavigation() {
        val state = LmsNoticeAckState()
        val route = AppRoute.Lms(messages = true)
        state.markResolved(route, "account-a")

        assertTrue(state.isResolved(route, "account-a"))
        assertTrue(state.isResolved(route, "account-a"))
        assertFalse(state.isResolved(route, "account-b"))

        state.retainOnly(AppRoute.Lms(), "account-a")
        assertFalse(state.isResolved(route, "account-a"))
    }
}
