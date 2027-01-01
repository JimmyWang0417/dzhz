package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.network.l10n.NetworkStrings
import com.xjtu.toolbox.plugin.api.PluginApi

internal fun PluginManifest.apiVersionError() = apiVersionError(PluginApi.VERSION)
internal fun PluginManifest.hostVersionError() = hostVersionError(BuildConfig.VERSION_CODE)

internal fun PluginManifest.androidCompatibilityError(): String? =
    apiVersionError() ?: hostVersionError() ?: requiredCapabilityError()

internal fun PluginManifest.requiredCapabilityError(): String? {
    if (requiredCapabilities.isEmpty()) return null
    val missing = PluginMarket.androidHostEnvironment().missingCapabilities(type, requiredCapabilities)
    return if (missing.isEmpty()) null else NetworkStrings.current.artifactSelectMissingCapability(missing.joinToString(", "))
}

/** Keep incompatible installations available for update or removal without activating them. */
internal fun PluginRecord.forAndroidHost(): PluginRecord {
    if (manifest.requiredCapabilities.isEmpty() && grantedCapabilities.isEmpty()) return this
    val env = PluginMarket.androidHostEnvironment()
    val canEnable = env.missingCapabilities(manifest.type, manifest.requiredCapabilities).isEmpty()
    val unavailable = env.missingCapabilities(manifest.type, grantedCapabilities)
    return copy(enabled = enabled && canEnable, grantedCapabilities = grantedCapabilities - unavailable.toSet())
}

internal fun validatePackageManifest(manifest: PluginPackageManifest) =
    validatePackageManifest(manifest, PluginApi.VERSION)
