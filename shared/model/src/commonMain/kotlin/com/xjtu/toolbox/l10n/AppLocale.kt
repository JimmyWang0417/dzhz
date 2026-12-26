package com.xjtu.toolbox.l10n

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.util.singletonState

/** 实际生效的界面语言。 */
enum class ResolvedLanguage(val tag: String) {
    ZH_CN("zh-CN"),
    EN("en"),
    ;

    companion object {
        fun fromLanguageTag(tag: String?): ResolvedLanguage {
            val normalized = tag?.trim()?.lowercase().orEmpty()
            return if (normalized.startsWith("en")) EN else ZH_CN
        }
    }
}

/** 用户在设置中选择的语言偏好。 */
enum class AppLanguage(val storageKey: String) {
    SYSTEM(SettingsStore.APP_LANGUAGE_SYSTEM),
    ZH_CN(SettingsStore.APP_LANGUAGE_ZH_CN),
    EN(SettingsStore.APP_LANGUAGE_EN),
    ;

    companion object {
        fun fromStorageKey(raw: String?): AppLanguage = when (raw?.trim()?.lowercase()) {
            "zh-cn", "zh", "zh_cn" -> ZH_CN
            "en", "en_us", "en-us" -> EN
            else -> SYSTEM
        }
    }
}

/** 读取当前系统 / 浏览器的首选语言并映射为 [ResolvedLanguage]。 */
expect fun systemLanguage(): ResolvedLanguage

/** 将应用内语言偏好同步到宿主平台（例如 Android 13+ 的系统应用语言设置）。 */
expect fun syncPlatformLanguage(language: AppLanguage)

/**
 * 全局响应式语言状态：
 * - 在 Compose 中读取 [current] 会自动订阅变化，切换语言即时重组（免重启）。
 * - 非 Compose 层（ViewModel、数据层、通知等）也可直接同步读取 [current]。
 */
object AppLocale {
    private var loaded by singletonState { mutableStateOf(false) }
    private var storedPreference by singletonState { mutableStateOf(AppLanguage.SYSTEM) }
    private var systemLocaleVersion by singletonState { mutableIntStateOf(0) }
    private var testOverride by singletonState { mutableStateOf<ResolvedLanguage?>(null) }

    val preference: AppLanguage
        get() {
            ensureLoaded()
            return storedPreference
        }

    val current: ResolvedLanguage
        get() {
            testOverride?.let { return it }
            return when (preference) {
                AppLanguage.SYSTEM -> {
                    // 订阅系统语言变更信号，使 onConfigurationChanged 后 Compose 能原地重组
                    systemLocaleVersion
                    systemLanguage()
                }
                AppLanguage.ZH_CN -> ResolvedLanguage.ZH_CN
                AppLanguage.EN -> ResolvedLanguage.EN
            }
        }

    /**
     * 更新界面语言偏好。
     * 当 [persist] 为 true 时先落盘，写盘失败则返回 false 且不改动内存态，避免 UI 显示未落盘的假状态。
     */
    fun setPreference(language: AppLanguage, persist: Boolean = true): Boolean {
        if (persist) {
            val saved = runCatching { SettingsStore().appLanguage = language.storageKey }.isSuccess
            if (!saved) {
                // 部分平台（如 Web 存储接近配额）可能在主值已写入后才在元信息写入处抛异常；回读核对避免内存与存储分裂
                val actual = runCatching { AppLanguage.fromStorageKey(SettingsStore().appLanguage) }.getOrNull()
                if (actual != language) return false
            }
        }
        loaded = true
        storedPreference = language
        syncPlatformLanguage(language)
        return true
    }

    /**
     * 从持久化存储重新读取（进程启动或导入备份后调用）。
     * [syncPlatform] 为 true 时同步通知宿主平台（如 Android 13+ LocaleManager），确保恢复/升级后的对齐。
     */
    fun reloadFromStore(syncPlatform: Boolean = true) {
        val saved = runCatching { SettingsStore().appLanguage }.getOrNull()
        val resolved = AppLanguage.fromStorageKey(saved)
        storedPreference = resolved
        loaded = true
        if (syncPlatform) {
            syncPlatformLanguage(resolved)
        }
    }

    /** 宿主收到系统配置（locale）变化时调用，驱动「跟随系统」模式下原地重组。 */
    fun notifySystemLocaleChanged() {
        systemLocaleVersion++
    }

    /** 仅用于单测：固定生效语言；传 null 清除覆盖。 */
    fun overrideForTest(language: ResolvedLanguage?) {
        testOverride = language
    }

    private fun ensureLoaded() {
        if (!loaded) {
            reloadFromStore(syncPlatform = false)
        }
    }
}
