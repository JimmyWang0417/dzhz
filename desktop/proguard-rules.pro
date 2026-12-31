# 桌面端 (:desktop ProGuard) 专有规则；与 Android 共用的规则在 gradle/proguard-common.pro。

# ── 仅裁剪未用代码并剥离冗余调试属性，保留全部存活类与成员原名 ────────────────
# 启用 obfuscate=true 是为了触发 ProGuard 的 AttributeShrinker 清理 LocalVariableTable /
# SourceDebugExtension 等调试属性；同时用 -keepnames / -keepclassmembernames（均允许裁剪）
# 保持存活的类名、接口名与方法/字段名不变，避免跨平台反射、ServiceLoader、JNA/JNI、
# kotlinx.serialization 与可读崩溃堆栈因重命名出错。
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,AnnotationDefault
-keepnames class **
-keepclassmembernames class ** { *; }

# ── 桌面入口与主类 ──────────────────────────────────────────────────────────
-keep class com.xjtu.toolbox.desktop.MainKt {
    public static void main(java.lang.String[]);
}

# ── androidx.annotation.Keep ────────────────────────────────────────────────
-keep @androidx.annotation.Keep class * { *; }
-keepclasseswithmembers class * {
    @androidx.annotation.Keep <methods>;
}
-keepclasseswithmembers class * {
    @androidx.annotation.Keep <fields>;
}
-keepclasseswithmembers class * {
    @androidx.annotation.Keep <init>(...);
}

# ── Ktor（ServiceLoader + AtomicFU）────────────────────────────────────────
-keepclassmembers class io.ktor.** {
    volatile <fields>;
}
-keep interface io.ktor.client.HttpClientEngineContainer { *; }
-keep class * implements io.ktor.client.HttpClientEngineContainer { *; }
-keep interface io.ktor.serialization.kotlinx.KotlinxSerializationExtensionProvider { *; }
-keep class * implements io.ktor.serialization.kotlinx.KotlinxSerializationExtensionProvider { *; }
-dontwarn io.ktor.**

# ── Coil 3（ServiceLoader）──────────────────────────────────────────────────
-keep class coil3.util.DecoderServiceLoaderTarget { *; }
-keep class coil3.util.FetcherServiceLoaderTarget { *; }
-keep class coil3.util.ServiceLoaderComponentRegistry { *; }
-keep class * implements coil3.util.DecoderServiceLoaderTarget { *; }
-keep class * implements coil3.util.FetcherServiceLoaderTarget { *; }
-dontwarn coil3.**

# ── kotlinx.coroutines Swing Main dispatcher（ServiceLoader）──────────────────
# Compose 1.13 默认规则里已有 `-keep class kotlinx.coroutines.swing.SwingDispatcherFactory`，
# 这里显式补全 `{ *; }`，避免后续升级默认规则变动影响 Dispatchers.Main。
-keep class kotlinx.coroutines.swing.SwingDispatcherFactory { *; }

# ── 桌面端可选运行期类 ──────────────────────────────────────────────────────
-dontwarn com.google.re2j.**
-dontwarn com.hrm.latex.**
-dontwarn org.slf4j.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn java.lang.management.**
-dontwarn javax.naming.**
-dontwarn java.net.http.**
-dontwarn sun.misc.Unsafe

# ── JNA（Windows DPAPI / Toast、Linux libsecret）───────────────────────────
-keep class com.sun.jna.* { *; }
-keep class com.sun.jna.ptr.** { *; }
-keep class com.sun.jna.internal.** { *; }
-keep class com.sun.jna.win32.** { *; }
-keep class com.xjtu.toolbox.** implements com.sun.jna.Library { *; }
-keepclassmembers class * extends com.sun.jna.Library { *; }
-keepclassmembers class * extends com.sun.jna.Structure { *; }
-keepclassmembers class * extends com.sun.jna.Callback { *; }
-keep class com.sun.jna.platform.win32.Crypt32 { *; }
-keep class com.sun.jna.platform.win32.Crypt32Util { *; }
-keep class com.sun.jna.platform.win32.WinCrypt { *; }
-keep class com.sun.jna.platform.win32.WinCrypt$* { *; }
-keep class com.sun.jna.platform.win32.Kernel32 { *; }
-keep class com.sun.jna.platform.win32.Kernel32Util { *; }
-keep class com.sun.jna.platform.win32.Guid { *; }
-keep class com.sun.jna.platform.win32.Guid$* { *; }
-keep class com.sun.jna.platform.win32.WinDef { *; }
-keep class com.sun.jna.platform.win32.WinDef$* { *; }
-keep class com.sun.jna.platform.win32.WinNT { *; }
-keep class com.sun.jna.platform.win32.WinNT$* { *; }
-keep class com.sun.jna.platform.win32.WinBase { *; }
-keep class com.sun.jna.platform.win32.WinBase$* { *; }
-keep class com.sun.jna.platform.win32.Win32Exception { *; }
-dontwarn com.sun.jna.**
-dontnote com.sun.jna.**

# ── Rive-CMP（小岱骨骼角色 JNI）─────────────────────────────────────────────
-keep class dev.muazkadan.rivecmp.RiveDesktop { *; }
-keep class dev.muazkadan.rivecmp.native.** { *; }
-dontwarn dev.muazkadan.rivecmp.**

# ── Compose Multiplatform Resources ─────────────────────────────────────────
-keep class org.jetbrains.compose.resources.** { *; }
-keep class xjtutoolbox.shared.designsystem.generated.resources.** { *; }
-keep class com.hrm.latex.fonts.katex.resources.** { *; }

# ── Lifecycle ViewModel ─────────────────────────────────────────────────────
-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}

# ── Sparkle JNI 桥 ────────────────────────────────────────────────────────
-keep class com.xjtu.toolbox.desktop.SparkleBridge { *; }
