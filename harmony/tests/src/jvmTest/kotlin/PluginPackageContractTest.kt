package com.xjtu.toolbox.plugin

import kotlin.test.*

class PluginPackageContractTest {
    private val required = listOf(PACKAGE_MANIFEST_NAME, PACKAGE_SIGNATURE_NAME)
    private val web = PluginPackageManifest(
        id = "test.web", name = "页面", versionCode = 4, minAppVersionCode = 109,
        type = "web", pubkey = "fixture",
        web = PluginWebPart("https://example.org/home", origins = listOf("https://example.org"), vpn = "optional_on"),
    )

    @Test fun archivePathsAreCheckedBeforeReadingTheManifest() {
        validatePluginEntries(required + listOf("images/", "images/icon.png"))
        for (bad in listOf("/a", "../a", "a/../b", "a\\b", "a//b", "a\u0000b", PACKAGE_MANIFEST_NAME)) {
            assertFailsWith<IllegalArgumentException> { validatePluginEntries(required + bad) }
        }
        assertFailsWith<IllegalArgumentException> { validatePluginEntries(required.drop(1)) }
        assertFailsWith<IllegalArgumentException> { validatePluginEntries(required + (1..63).map(Int::toString)) }
    }

    @Test fun onlyNewerUpdatesWithMatchingVerifiedKeysAreAccepted() {
        val manifest = web.toRuntimeManifest()
        val previous = PluginRecord(web.id, 3, "3", signerSha256 = "key", manifest = manifest.copy(versionCode = 3))
        manifest.requireInstallable(109, "key", previous)
        assertFailsWith<IllegalArgumentException> { manifest.requireInstallable(108, "key", null) }
        assertFailsWith<IllegalArgumentException> { manifest.requireInstallable(109, "changed", previous) }
        for (version in 2..3) {
            assertFailsWith<IllegalArgumentException> { manifest.copy(versionCode = version).requireInstallable(109, "key", previous) }
        }
    }

    @Test fun webUsesManifestDefaultsAndHonorsOnlyOptionalOverrides() {
        validatePackageManifest(web, 2)
        val runtime = web.toRuntimeManifest()
        val record = PluginRecord(web.id, 4, "4", manifest = runtime)
        assertTrue(record.webVpnEnabled())
        assertFalse(record.copy(vpnOverride = false).webVpnEnabled())
        assertTrue(record.copy(manifest = runtime.copy(webVpn = "required"), vpnOverride = false).webVpnEnabled())
        assertFalse(record.copy(manifest = runtime.copy(webVpn = "off"), vpnOverride = true).webVpnEnabled())
        assertEquals(listOf("https://example.org"), runtime.webOrigins)
        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(web.copy(web = PluginWebPart("http://example.org/")), 2)
        }
        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(web.copy(web = PluginWebPart("https://example.org/", casSites = listOf("missing"))), 2)
        }
    }

    @Test fun parsingDexMetadataNeverPromotesItToAWebEntry() {
        val bytes = """{"id":"test.dex","name":"样例","versionCode":1,"type":"dex","apiVersion":2,
            "dex":{"apk":"plugin.apk","entryClass":"example.Entry","pages":[{"id":"page","title":"页面"}]},
            "files":[{"path":"plugin.apk","sha256":"${"0".repeat(64)}","size":32}],"pubkey":"fixture"}""".encodeToByteArray()
        val pkg = parsePackageManifest(bytes)
        validatePackageManifest(pkg, 2)
        assertFalse(pkg.toRuntimeManifest().isWeb)
        assertFailsWith<IllegalArgumentException> { validatePackageManifest(pkg, 3) }
        assertFailsWith<IllegalArgumentException> { validatePackageManifest(pkg.copy(files = emptyList()), 2) }
    }
}
