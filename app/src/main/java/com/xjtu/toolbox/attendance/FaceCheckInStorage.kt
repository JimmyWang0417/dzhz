package com.xjtu.toolbox.attendance

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.util.WebViewAccountStorage
import java.util.UUID

/** 未确认的默认会话不得接收 App 的认证票据。 */
internal enum class FaceStorage(val shareLogin: Boolean) {
    CONFIRMED(true), ISOLATED(true), SINGLE_ACCOUNT(false), BLOCKED(false),
}

internal fun faceStorage(
    confirmed: Boolean,
    supportsProfiles: () -> Boolean,
    legacySingleAccount: () -> Boolean,
): FaceStorage = when {
    confirmed -> FaceStorage.CONFIRMED
    supportsProfiles() -> FaceStorage.ISOLATED
    legacySingleAccount() -> FaceStorage.SINGLE_ACCOUNT
    else -> FaceStorage.BLOCKED
}

internal suspend fun prepareFaceStorage(context: Context, owner: String): FaceStorage =
    faceStorage(
        confirmed = WebViewAccountStorage.awaitReady(
            context,
            requireConfirmed = true,
            // 再进入时重新检查能力。仍不支持时不得反复清空其他网页正在使用的 Cookie。
            retryUnsupported = WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA),
        ),
        supportsProfiles = { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) },
        legacySingleAccount = {
            WebViewAccountStorage.legacyCleanupFor(context, owner) && AccountStore().isOnlyActiveAccount(owner)
        },
    )

private const val PROFILE_PREFIX = "dzhz-face-"

/**
 * 账号或登录代数改变后不再使用旧名称。重试和旋转屏幕复用同一次登录的会话。
 * WebView 不允许删除已载入内存的 Profile，下一进程首次使用时再清理，仅处理本功能的随机名称。
 */
internal class FaceProfileNames {
    private var identity: Pair<String, Long>? = null
    private var name: String? = null

    fun forLogin(owner: String, epoch: Long, cleanup: (String) -> Unit): String {
        val key = owner to epoch
        if (identity == null) cleanup(PROFILE_PREFIX)
        if (identity != key) {
            name = PROFILE_PREFIX + UUID.randomUUID()
            identity = key
        }
        return checkNotNull(name)
    }
}

private val faceProfiles = FaceProfileNames()

/** 在设置 WebView、写 Cookie 或发起导航之前绑定。隔离失败绝不回落到默认 CookieManager。 */
internal fun bindFaceStorage(web: WebView, storage: FaceStorage, owner: String, epoch: Long): CookieManager {
    check(storage != FaceStorage.BLOCKED)
    if (storage != FaceStorage.ISOLATED) return CookieManager.getInstance()
    check(WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))
    val name = faceProfiles.forLogin(owner, epoch) { prefix ->
        val store = ProfileStore.getInstance()
        store.allProfileNames.filter { it.startsWith(prefix) }.forEach { old ->
            runCatching { store.deleteProfile(old) }
        }
    }
    WebViewCompat.setProfile(web, name)
    val profile = WebViewCompat.getProfile(web)
    check(profile.name == name)
    return profile.cookieManager
}
