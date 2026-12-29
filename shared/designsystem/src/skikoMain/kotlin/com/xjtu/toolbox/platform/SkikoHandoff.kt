package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.xjtu.toolbox.ui.l10n.CommonStrings
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** 复制仅作为桌面/浏览器明确的能力回退，绝不作为取消系统面板后的响应。 */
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
                    ShareResult.FAILED -> showFailure(CommonStrings.current.shareUnavailable)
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
                // 返回 null 表示仅支持复制；原生拨号盘打开失败时绝不自动复制。
                val result: DialResult? = openSkikoDialer(number)
                ensureActive()
                if (result == null) copy(number) else result.report()
            }
        }
    }
}

internal expect suspend fun shareSkikoLink(title: String, url: String): ShareResult
internal expect suspend fun openSkikoDialer(number: String): DialResult?
