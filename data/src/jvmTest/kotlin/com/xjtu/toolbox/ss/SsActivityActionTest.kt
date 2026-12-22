package com.xjtu.toolbox.ss

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SsActivityActionTest {
    private val detail = SsActivityDetail(
        SsActivity("a", "讲座", "", "", "", "", SsActivityStatus.ONGOING, 0, "", null),
        "", "", "", needApply = true, applyMode = SsApplyMode.ONE_CLICK, applyStart = "", applyEnd = "",
        quota = null, needReview = false, applied = true, canCancel = true, onsiteSignIn = true,
    )

    @Test fun actionsBelongToOneLoadedDetailAndOneAccount() {
        assertTrue(ownsActivityAction(detail, detail, "a", current = true, busy = false))
        assertFalse(ownsActivityAction(detail, detail, "a", current = true, busy = true))
        assertFalse(ownsActivityAction(detail, detail, "a", current = false, busy = false))
        assertFalse(ownsActivityAction(detail, null, null, current = true, busy = false))
        assertFalse(ownsActivityAction(detail, detail, "b", current = true, busy = false))
        // Returning from a web form can replace a detail with structurally identical data.
        assertFalse(ownsActivityAction(detail, detail.copy(), "a", current = true, busy = false))
    }

    @Test fun withdrawnOrEndedActivityCannotUseThePreviousSignPrompt() {
        assertTrue(detail.canSignOnSite)
        assertFalse(detail.copy(applied = false).canSignOnSite)
        assertFalse(detail.copy(onsiteSignIn = false).canSignOnSite)
        assertFalse(detail.copy(base = detail.base.copy(status = SsActivityStatus.ENDED)).canSignOnSite)
    }
}
