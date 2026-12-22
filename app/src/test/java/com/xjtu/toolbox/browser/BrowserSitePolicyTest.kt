package com.xjtu.toolbox.browser

import android.app.Activity
import android.app.Application
import android.view.View
import android.widget.FrameLayout
import com.xjtu.toolbox.util.recoverFromRendererGone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BrowserSitePolicyTest {
    @Test fun onlyTheSelectedViewHoldsAndRestoresTheLatestWindowState() {
        val run = GestureLockedWebView(RuntimeEnvironment.getApplication())
        val other = GestureLockedWebView(RuntimeEnvironment.getApplication())
        try {
            run.dispatchWindowVisibilityChanged(View.INVISIBLE)
            assertEquals(View.INVISIBLE, run.rendererVisibility)
            run.setPageBusy(true)
            assertTrue(run.keepScreenOn)
            run.holdForRun(true)
            run.setPageBusy(true)
            assertFalse(run.keepScreenOn)
            run.dispatchWindowVisibilityChanged(View.GONE)
            other.dispatchWindowVisibilityChanged(View.GONE)
            assertEquals(View.VISIBLE, run.rendererVisibility)
            assertEquals(View.GONE, other.rendererVisibility)
            run.holdForRun(false)
            assertTrue(run.keepScreenOn)
            assertEquals(View.GONE, run.rendererVisibility)
            run.dispatchWindowVisibilityChanged(View.INVISIBLE)
            assertEquals(View.INVISIBLE, run.rendererVisibility)
        } finally {
            run.destroy()
            other.destroy()
        }
    }

    @Test fun losingTheOwnerDisposesExactlyOnceAndCannotReactivateTheView() {
        var current = true
        var bound = 0
        var released = 0
        val view = GestureLockedWebView(RuntimeEnvironment.getApplication())
        val policy = BrowserSitePolicy(allowsNavigation = { true }, active = { current }, bind = { web ->
            assertSame(view, web)
            bound++
            val release: () -> Unit = { released++ }
            release
        })
        view.bindSite(policy)
        view.bindSite(policy)
        view.holdForRun(true)
        current = false
        view.dispatchWindowVisibilityChanged(View.GONE)
        assertFalse(view.checkBinding())
        assertEquals(1, released)
        current = true
        view.holdForRun(true)
        view.bindSite(policy)
        assertEquals(View.GONE, view.rendererVisibility)
        view.destroy()
        assertEquals(1, bound)
        assertEquals(1, released)
    }

    @Test fun anInactiveAccountCannotBindEvenBeforeFirstLoad() {
        val view = GestureLockedWebView(RuntimeEnvironment.getApplication())
        view.bindSite(BrowserSitePolicy(allowsNavigation = { true }, active = { false }, bind = { error("stale session") }))
        assertFalse(view.checkBinding())
        view.destroy()
    }

    @Test fun detachAndRendererFailureBothReleaseBeforeDestroy() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val parent = FrameLayout(activity.get())
            activity.get().setContentView(parent)
            var releases = 0
            val policy = BrowserSitePolicy(allowsNavigation = { true }, bind = { _ -> { releases++ } })
            val detached = GestureLockedWebView(activity.get())
            parent.addView(detached)
            detached.bindSite(policy)
            detached.holdForRun(true)
            parent.removeView(detached)
            assertEquals(1, releases)
            detached.destroy()
            val crashed = GestureLockedWebView(activity.get())
            crashed.bindSite(policy)
            crashed.holdForRun(true)
            crashed.recoverFromRendererGone { assertEquals(2, releases) }
            crashed.disposeBinding()
            assertEquals(2, releases)
        } finally {
            activity.pause().stop().destroy()
        }
    }
}
