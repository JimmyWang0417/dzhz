package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Copy is an explicit desktop/browser capability fallback, never a response to a cancelled panel. */
internal enum class ShareResult { HANDED_OFF, COPY_LINK, FAILED, CANCELLED }

@Composable
actual fun rememberShareLink(): (String, String) -> Unit {
    val scope = rememberCoroutineScope()
    val copy = rememberCopyText()
    return remember(scope, copy) {
        { title, url ->
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                ensureActive()
                val result = shareSkikoLink(title, url)
                ensureActive()
                when (result) {
                    ShareResult.HANDED_OFF, ShareResult.CANCELLED -> Unit
                    ShareResult.COPY_LINK -> copy(url)
                    ShareResult.FAILED -> showBriefMessage("无法打开系统分享面板")
                }
            }
        }
    }
}

@Composable
actual fun rememberPhoneDialer(): (String) -> Unit {
    val scope = rememberCoroutineScope()
    val copy = rememberCopyText()
    return remember(scope, copy) {
        { number ->
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                ensureActive()
                // null means copy-only. A failed native dialer must never copy automatically.
                val result: DialResult? = openSkikoDialer(number)
                ensureActive()
                if (result == null) copy(number) else result.report()
            }
        }
    }
}

internal expect suspend fun shareSkikoLink(title: String, url: String): ShareResult
internal expect suspend fun openSkikoDialer(number: String): DialResult?
