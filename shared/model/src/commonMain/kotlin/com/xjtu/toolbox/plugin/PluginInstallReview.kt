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

private fun canonicalCapabilityId(id: String): String = PluginCapabilityMatrix.canonicalId(id)

/** An explicit denial takes precedence over any grants carried forward from an older version. */
fun PluginManifest.missingRequiredConsent(granted: Collection<String>, denied: Collection<String>): List<String> {
    if (requiredCapabilities.isEmpty()) return emptyList()
    val allowed = granted.map(::canonicalCapabilityId).toSet()
    val refused = denied.map(::canonicalCapabilityId).toSet()
    return requiredCapabilities.map(::canonicalCapabilityId).distinct().filter { id ->
        id in refused || (id in PluginCapabilityMatrix.CONSENT_CAPABILITY_IDS && id !in allowed)
    }
}

/** Returns sensitive capabilities newly introduced compared with the previous declaration or grants. */
fun PluginInstallReview.newSensitiveCapabilities(sensitiveSet: Set<String>): List<String> {
    val canonicalSensitive = sensitiveSet.map(::canonicalCapabilityId).toSet()
    val previouslyKnown = (
        previousRecord?.manifest?.requiredCapabilities.orEmpty() +
            previousRecord?.manifest?.optionalCapabilities.orEmpty() +
            previousRecord?.grantedCapabilities.orEmpty()
        ).map(::canonicalCapabilityId).toSet()
    return (manifest.requiredCapabilities + manifest.optionalCapabilities)
        .map(::canonicalCapabilityId)
        .distinct()
        .filter { it in canonicalSensitive && it !in previouslyKnown }
}

/** Returns required capabilities not supported by the current host runtime. */
fun PluginInstallReview.missingRequiredCapabilities(supportedSet: Set<String>): List<String> {
    val canonicalSupported = supportedSet.map(::canonicalCapabilityId).toSet()
    return manifest.requiredCapabilities
        .map(::canonicalCapabilityId)
        .distinct()
        .filter { it !in canonicalSupported }
}

/** Returns optional capabilities not supported by the current host runtime (graceful degradation). */
fun PluginInstallReview.degradedOptionalCapabilities(supportedSet: Set<String>): List<String> {
    val canonicalSupported = supportedSet.map(::canonicalCapabilityId).toSet()
    return manifest.optionalCapabilities
        .map(::canonicalCapabilityId)
        .distinct()
        .filter { it !in canonicalSupported }
}

/** Builds a PluginRecord capturing explicit capability decisions and update provenance. */
fun PluginInstallReview.installRecordWithCapabilities(
    signerSha256: String,
    installedAt: Long,
    grantedCapabilities: List<String>,
    deniedCapabilities: List<String>,
    updateSource: String = previousRecord?.updateSource.orEmpty(),
): PluginRecord {
    val granted = grantedCapabilities.map(::canonicalCapabilityId).distinct()
    val grantedSet = granted.toSet()
    val denied = deniedCapabilities
        .map(::canonicalCapabilityId)
        .distinct()
        .filterNot { it in grantedSet }
    return installRecord(signerSha256, installedAt).copy(
        grantedCapabilities = granted,
        deniedCapabilities = denied,
        updateSource = updateSource,
    )
}

/** 新装界面扩展默认关闭；更新仅在同目标下继承开关，跨类型更新则默认关闭。 */
fun pluginShouldStartEnabled(manifest: PluginManifest, previous: PluginRecord?): Boolean = when {
    manifest.isWebUi -> previous?.manifest?.isWebUi == true &&
        previous.manifest.webUiTarget == manifest.webUiTarget && previous.enabled
    previous?.manifest?.isWebUi == true -> false
    // 更新沿用原来的开关：停用过的不因为更新又开起来
    else -> previous?.enabled ?: true
}
