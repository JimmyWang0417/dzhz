package com.xjtu.toolbox.plugin

/** 安装弹窗与最终落盘必须对应同一份已审查的版本与权限清单。 */
interface PluginInstallReview {
    val manifest: PluginManifest
    val previousRecord: PluginRecord?
    val oldVersionName: String? get() = previousRecord?.versionName
    val startsEnabled: Boolean get() = pluginShouldStartEnabled(manifest, previousRecord)
    val isUpdate: Boolean get() = previousRecord != null
}

fun PluginInstallReview.requireCurrent(records: List<PluginRecord>) {
    check(records.firstOrNull { it.id == manifest.id } == previousRecord) {
        "插件状态已变化，请重新选择安装包并确认。"
    }
}

fun PluginInstallReview.installRecord(signerSha256: String, installedAt: Long): PluginRecord =
    PluginRecord(
        id = manifest.id,
        versionCode = manifest.versionCode,
        versionName = manifest.version,
        root = "${manifest.id}/${manifest.versionCode}",
        apk = manifest.dexApk,
        signerSha256 = signerSha256,
        enabled = startsEnabled,
        toolsEnabled = false,
        installedAt = installedAt,
        manifest = manifest,
    )

/** 新装界面扩展默认关闭；更新仅在同目标下继承开关，跨类型更新则默认关闭。 */
fun pluginShouldStartEnabled(manifest: PluginManifest, previous: PluginRecord?): Boolean = when {
    manifest.isWebUi -> previous?.manifest?.isWebUi == true &&
        previous.manifest.webUiTarget == manifest.webUiTarget && previous.enabled
    previous?.manifest?.isWebUi == true -> false
    // 更新沿用原来的开关：停用过的不因为更新又开起来
    else -> previous?.enabled ?: true
}
