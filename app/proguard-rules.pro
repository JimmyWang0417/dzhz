# Android (:app R8) 专有规则；与桌面端共用的规则在 gradle/proguard-common.pro。

# ── 调试信息 ──────────────────────────
-renamesourcefileattribute SourceFile

# ── Kotlin 元数据 ─────────────────────
-keep class kotlin.Metadata { *; }

# ── AndroidX Security (EncryptedSharedPreferences) ──
# 保留整包 keep，不要动：AccountStore 在 Tink/security-crypto 初始化失败时会清掉
# 本地保存的全部账号（shared_prefs 下 xjtu_accounts* 文件），这条规则出一点问题
# 后果是用户账号被清空，而这个库只有十来个类，删了也省不出体积，不值当冒这个险。
-keep class androidx.security.crypto.** { *; }

# ── 移除 debug/verbose 日志（安全：避免泄露 token/cookie 信息）──
# release 与 preview 共用：预览版与正式版用同一套 R8 规则。
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}

# ── 插件 API（plugin/api）──
# 插件 APK 单独编译，按原类名引用这些接口；宿主 R8 改了名，插件就找不到宿主。
# 真正的契约在 plugin/api/consumer-rules.pro；这里显式再写一条，避免 consumer 规则没生效。
-keep class com.xjtu.toolbox.plugin.api.** { *; }

# ── 插件：共享 lifecycle / savedstate ──
# 插件 ComposeView 用父加载器的 LifecycleOwner / SavedStateRegistryOwner / R.id，
# 这些类被 R8 改名后插件按原类名就找不到了；它们体量不大，整包保留。
-keep class androidx.lifecycle.** { *; }
-keep class androidx.savedstate.** { *; }

# 插件代码和宿主的 lifecycle 一起用宿主 Kotlin stdlib；R8 改名后插件按原类名找不到。
-keep class kotlin.** { *; }
