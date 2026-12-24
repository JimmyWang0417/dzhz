package com.xjtu.toolbox.browser

import android.app.Application
import android.content.ActivityNotFoundException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BrowserExternalSchemeTest {

    @Test fun silentSchemeFailureDoesNotNotifyNoApp() {
        var warned = false
        var fallback: String? = null
        dispatchExternalScheme(
            url = "weixin://dl/business/?t=demo",
            userGesture = false,
            startActivity = { throw ActivityNotFoundException("no app") },
            loadFallback = { fallback = it },
            onNoApp = { warned = true },
        )
        assertFalse(warned)
        assertNull(fallback)
    }

    @Test fun userClickedSchemeFailureNotifiesNoApp() {
        var warned = false
        dispatchExternalScheme(
            url = "weixin://dl/business/?t=demo",
            userGesture = true,
            startActivity = { throw ActivityNotFoundException("no app") },
            onNoApp = { warned = true },
        )
        assertTrue(warned)
    }

    @Test fun silentIntentSchemeWithHttpFallbackLoadsFallbackWithoutToast() {
        var warned = false
        var fallback: String? = null
        dispatchExternalScheme(
            url = "intent://probe#Intent;scheme=dzhztest;S.browser_fallback_url=https://example.org/fallback;end",
            userGesture = false,
            startActivity = { throw ActivityNotFoundException("no app") },
            loadFallback = { fallback = it },
            onNoApp = { warned = true },
        )
        assertFalse(warned)
        assertEquals("https://example.org/fallback", fallback)
    }

    @Test fun silentIntentSchemeIgnoresNonHttpFallbackWithoutToast() {
        var warned = false
        var fallback: String? = null
        dispatchExternalScheme(
            url = "intent://probe#Intent;scheme=dzhztest;S.browser_fallback_url=javascript:alert(1);end",
            userGesture = false,
            startActivity = { throw ActivityNotFoundException("no app") },
            loadFallback = { fallback = it },
            onNoApp = { warned = true },
        )
        assertFalse(warned)
        assertNull(fallback)
    }

    @Test fun successfulExternalSchemeDoesNotFallbackOrNotify() {
        var started = false
        var warned = false
        var fallback: String? = null
        dispatchExternalScheme(
            url = "alipays://platformapi/startapp",
            userGesture = true,
            startActivity = { started = true },
            loadFallback = { fallback = it },
            onNoApp = { warned = true },
        )
        assertTrue(started)
        assertFalse(warned)
        assertNull(fallback)
    }

    @Test fun uppercaseHttpFallbackSchemeIsAccepted() {
        var warned = false
        var fallback: String? = null
        dispatchExternalScheme(
            url = "intent://probe#Intent;scheme=dzhztest;S.browser_fallback_url=HTTPS://example.org/fallback;end",
            userGesture = true,
            startActivity = { throw ActivityNotFoundException("no app") },
            loadFallback = { fallback = it },
            onNoApp = { warned = true },
        )
        assertFalse(warned)
        assertEquals("HTTPS://example.org/fallback", fallback)
    }

    @Test fun disallowedFallbackOriginIsRejectedAndRespectsGestureGate() {
        var silentWarned = false
        var silentFallback: String? = null
        dispatchExternalScheme(
            url = "intent://probe#Intent;scheme=dzhztest;S.browser_fallback_url=https://evil.example/fallback;end",
            userGesture = false,
            startActivity = { throw ActivityNotFoundException("no app") },
            loadFallback = { silentFallback = it },
            isFallbackAllowed = { false },
            onNoApp = { silentWarned = true },
        )
        assertNull(silentFallback)
        assertFalse(silentWarned)

        var gestureWarned = false
        var gestureFallback: String? = null
        dispatchExternalScheme(
            url = "intent://probe#Intent;scheme=dzhztest;S.browser_fallback_url=https://evil.example/fallback;end",
            userGesture = true,
            startActivity = { throw ActivityNotFoundException("no app") },
            loadFallback = { gestureFallback = it },
            isFallbackAllowed = { false },
            onNoApp = { gestureWarned = true },
        )
        assertNull(gestureFallback)
        assertTrue(gestureWarned)
    }
}
