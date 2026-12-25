package com.xjtu.toolbox.venue

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.xjtu.toolbox.platform.keyValueStore

@Composable
fun MobileVenuePage(
    source: VenueSource,
    onBack: () -> Unit,
    onOpenBrowser: (String, String) -> Unit,
) {
    val hints = remember { keyValueStore("feature_hints") }
    VenueScreen(
        source = source,
        onBack = onBack,
        onOpenBrowser = onOpenBrowser,
        captchaHost = VenueSlideCaptchaHost,
        showFirstUseHint = !hints.getBoolean("venue_hint_shown", false),
        onFirstUseHintRead = { hints.putBoolean("venue_hint_shown", true) },
    )
}
