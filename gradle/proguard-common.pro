# Android (:app R8) 与桌面端 (:desktop ProGuard) 共用的裁剪与告警抑制规则。
# 平台差异规则分别放在 app/proguard-rules.pro 与 desktop/proguard-rules.pro：
# - 桌面端无重命名策略（-keepnames）不可放进这里，否则会关闭 Android 混淆；
# - Android 插件跨 ClassLoader 契约（如 -keep class kotlin.**）不可放进这里，否则会劣化桌面端裁剪体积。

# ── 调试信息 ──────────────────────────
-keepattributes SourceFile,LineNumberTable

# ── OkHttp ────────────────────────────
# OkHttp 自带 consumer 规则；-dontwarn 防止缺失的可选依赖让 R8 / ProGuard 失败
-dontwarn okhttp3.**
-dontwarn okio.**

# ── OkHttp Brotli ─────────────────────
-keep class okhttp3.brotli.** { *; }
-keep class org.brotli.** { *; }
-dontwarn org.brotli.**

# ── Jsoup ─────────────────────────────
# 不按名反射，无需 keep
-dontwarn org.jsoup.**

# ── flexmark HTML→Markdown（web_fetch，对应 smolagents markdownify）──
-dontwarn com.vladsch.flexmark.**

# ── Kotlin ────────────────────────────
-dontwarn kotlin.**
-keepclassmembers class **$WhenMappings { <fields>; }

# ── Compose ───────────────────────────
-dontwarn androidx.compose.**

# ── Miuix UI Library ──────────────────
# 不按名反射，无需 keep
-dontwarn top.yukonga.miuix.**

# ── kotlinx.serialization 多态密封类型 ──
# miuix-nav 返回栈（nav/AppRoute.kt）与小岱卡片（AgentWidget）均通过 kotlinx.serialization 序列化；
# 显式留住整个密封层级和生成的序列化器当保险。
-keep class com.xjtu.toolbox.nav.AppRoute { *; }
-keep class com.xjtu.toolbox.nav.AppRoute$* { *; }
-keep class com.xjtu.toolbox.agent.AgentWidget { *; }
-keep class * implements com.xjtu.toolbox.agent.AgentWidget { *; }
