package com.xjtu.toolbox.plugin

/** The prompt and commit must refer to the same inspected version and permissions. */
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

/** New UI extensions opt in; updates inherit only the same target, and type changes opt out. */
fun pluginShouldStartEnabled(manifest: PluginManifest, previous: PluginRecord?): Boolean = when {
    manifest.isWebUi -> previous?.manifest?.isWebUi == true &&
        previous.manifest.webUiTarget == manifest.webUiTarget && previous.enabled
    previous?.manifest?.isWebUi == true -> false
    else -> true
}
