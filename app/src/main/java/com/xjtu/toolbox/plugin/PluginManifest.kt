package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.plugin.api.PluginApi

internal fun PluginManifest.apiVersionError() = apiVersionError(PluginApi.VERSION)
internal fun PluginManifest.hostVersionError() = hostVersionError(BuildConfig.VERSION_CODE)
internal fun validatePackageManifest(manifest: PluginPackageManifest) =
    validatePackageManifest(manifest, PluginApi.VERSION)
