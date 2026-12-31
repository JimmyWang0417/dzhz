package com.xjtu.toolbox.desktop

import java.io.File

/**
 * macOS Sparkle 自动更新入口（JNI 实现在 `desktop/src/main/native/sparkle_bridge.m`）。
 * 只有经 `packageReleaseDmg` 嵌入 `Sparkle.framework` 且由实例所有者 [start] 成功启动后才 [isActive]；
 * `./gradlew :desktop:run`、非所有者实例、或 `startUpdater` 失败时 [isActive] 为 false，回退到 [DesktopUpdate]。
 */
internal object SparkleBridge {
    private val loaded: Boolean by lazy { loadNativeLibrary() }

    @Volatile
    private var started: Boolean = false

    private val isSupported: Boolean
        get() = loaded && nativeAvailable()

    val isActive: Boolean
        get() = isSupported && started

    fun start(): Boolean {
        if (!isSupported) return false
        started = nativeStart()
        return started
    }

    fun checkForUpdates() {
        if (isActive) nativeCheckForUpdates()
    }

    fun automaticallyChecksForUpdates(): Boolean =
        if (isActive) nativeGetAutomaticallyChecks() else false

    fun setAutomaticallyChecksForUpdates(enabled: Boolean) {
        if (isActive) nativeSetAutomaticallyChecks(enabled)
    }

    private fun loadNativeLibrary(): Boolean {
        if (!System.getProperty("os.name").orEmpty().startsWith("Mac", ignoreCase = true)) return false
        return runCatching {
            // 安装包里 desktop.jar 位于 Contents/app/，桥接库位于 Contents/Frameworks/
            val jarFile = File(SparkleBridge::class.java.protectionDomain.codeSource.location.toURI())
            val bundledLib = jarFile.parentFile?.parentFile?.let { File(it, "Frameworks/libdzhzsparkle.dylib") }
            if (bundledLib != null && bundledLib.isFile) {
                System.load(bundledLib.absolutePath)
            } else {
                System.loadLibrary("dzhzsparkle")
            }
            true
        }.getOrDefault(false)
    }

    @JvmStatic
    private external fun nativeAvailable(): Boolean

    @JvmStatic
    private external fun nativeStart(): Boolean

    @JvmStatic
    private external fun nativeCheckForUpdates()

    @JvmStatic
    private external fun nativeGetAutomaticallyChecks(): Boolean

    @JvmStatic
    private external fun nativeSetAutomaticallyChecks(enabled: Boolean)
}
