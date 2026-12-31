package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.BoundedZip
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.toHex
import java.io.ByteArrayOutputStream
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.Inflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class PluginJsManifestAndReviewTest {
    private val keys = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
    private val pubkey = Base64.getEncoder().encodeToString(keys.public.encoded)

    private val jvmZipCodec = object : BoundedZip.Codec {
        override fun crc32(previous: UInt, chunk: ByteArray, count: Int): UInt {
            if (previous == 0u) {
                val crc = CRC32()
                crc.update(chunk, 0, count)
                return crc.value.toUInt()
            }
            var crc = previous.inv()
            for (i in 0 until count) {
                crc = crc xor (chunk[i].toInt() and 0xff).toUInt()
                repeat(8) {
                    val mask = if (crc and 1u != 0u) 0xedb88320u else 0u
                    crc = (crc shr 1) xor mask
                }
            }
            return crc.inv()
        }

        override fun inflateRaw(input: ByteArray, offset: Int, length: Int, emit: (ByteArray, Int) -> Unit) {
            val inflater = Inflater(true)
            try {
                inflater.setInput(input, offset, length)
                val buffer = ByteArray(4096)
                while (!inflater.finished()) {
                    val count = inflater.inflate(buffer)
                    if (count > 0) emit(buffer, count)
                    else if (inflater.needsInput() || inflater.needsDictionary()) break
                }
            } finally {
                inflater.end()
            }
        }
    }

    private fun testZip(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, data) in entries) {
                val entry = ZipEntry(name).apply {
                    method = ZipEntry.STORED
                    size = data.size.toLong()
                    compressedSize = data.size.toLong()
                    crc = CRC32().also { it.update(data) }.value
                }
                zip.putNextEntry(entry)
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    private fun sign(bytes: ByteArray): ByteArray =
        Signature.getInstance("SHA256withECDSA").run {
            initSign(keys.private)
            update(bytes)
            sign()
        }.let { Base64.getMimeEncoder().encode(it) }

    private fun inspect(bytes: ByteArray): InspectedPackage {
        val zip = BoundedZip(bytes, MAX_PACKAGE_ENTRIES, MAX_PACKAGE_BYTES, jvmZipCodec)
        return inspectPluginPackage(zip.names, supportedApi = 2) { name, consume ->
            zip.read(name, consume)
        }
    }

    private fun sampleTool(name: String = "search"): PluginToolManifest = PluginToolManifest(
        name = name,
        definition = buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                put("name", name)
                put("description", "Search courses")
                put("parameters", Json.parseToJsonElement("""{"type":"object","properties":{"q":{"type":"string"}},"required":["q"]}"""))
            })
        },
    )

    private fun jsManifest(
        id: String = "top.dzhz.jsdemo",
        entry: String = "plugin.mjs",
        runtime: String = SUPPORTED_JS_RUNTIME,
        size: Long = 128L,
        sha: String = "a".repeat(64),
        pages: List<PluginPageManifest> = listOf(PluginPageManifest(id = "main", title = "主页")),
        tools: List<PluginToolManifest> = listOf(sampleTool()),
        requiredCapabilities: List<String> = listOf("cap.storage"),
        optionalCapabilities: List<String> = listOf("cap.reminder", "cap.focus_quiet"),
        httpDomains: List<String> = listOf("api.xjtu.edu.cn", "*.example.com"),
    ): PluginPackageManifest = PluginPackageManifest(
        id = id,
        name = "JS 示例",
        version = "1.0.0",
        versionCode = 1,
        minAppVersionCode = 107,
        type = "js",
        pubkey = pubkey,
        js = PluginJsPart(
            entry = entry,
            runtime = runtime,
            pages = pages,
            tools = tools,
            readerAssistant = PluginReaderAssistant(actionLabel = "伴读"),
        ),
        files = listOf(PluginFileEntry(path = entry, sha256 = sha, size = size)),
        requiredCapabilities = requiredCapabilities,
        optionalCapabilities = optionalCapabilities,
        httpDomains = httpDomains,
    )

    @Test
    fun jsPackagePassesEcdsaInspectionAndFlattensRuntimeManifest() {
        val script = "export function openPage() {} export function render() { return '{}'; }".encodeToByteArray()
        val manifest = jsManifest(size = script.size.toLong(), sha = sha256(script))
        val manifestBytes = AppJson.encodeToString(PluginPackageManifest.serializer(), manifest).encodeToByteArray()
        val archive = testZip(
            mapOf(
                PACKAGE_MANIFEST_NAME to manifestBytes,
                PACKAGE_SIGNATURE_NAME to sign(manifestBytes),
                "plugin.mjs" to script,
            ),
        )

        val inspected = inspect(archive)
        assertEquals("js", inspected.runtime.type)
        assertTrue(inspected.runtime.isJs)
        assertTrue(inspected.runtime.hasCodePages)
        assertFalse(inspected.runtime.isDeclarative)
        assertEquals("plugin.mjs", inspected.runtime.jsEntry)
        assertEquals(SUPPORTED_JS_RUNTIME, inspected.runtime.jsRuntime)
        assertEquals(listOf("cap.storage"), inspected.runtime.requiredCapabilities)
        assertEquals(listOf("cap.reminder", "cap.focus_quiet"), inspected.runtime.optionalCapabilities)
        assertEquals(listOf("api.xjtu.edu.cn", "*.example.com"), inspected.runtime.httpDomains)
        assertNull(inspected.runtime.apiVersionError(supportedApi = 2))

        // Tampered script fails SHA-256 verification.
        val tamperedArchive = testZip(
            mapOf(
                PACKAGE_MANIFEST_NAME to manifestBytes,
                PACKAGE_SIGNATURE_NAME to sign(manifestBytes),
                "plugin.mjs" to script + "/*x*/".encodeToByteArray(),
            ),
        )
        assertFailsWith<IllegalArgumentException> { inspect(tamperedArchive) }
    }

    @Test
    fun declarativeManifestValidatesAndFlattensWithoutFiles() {
        val manifest = PluginPackageManifest(
            id = "top.dzhz.palette",
            name = "阅读配色",
            version = "1.0.0",
            versionCode = 1,
            minAppVersionCode = 107,
            type = "declarative",
            pubkey = pubkey,
            declarative = PluginDeclarativePart(
                readerAssistant = PluginReaderAssistant(actionLabel = "问小岱"),
                readerAnnotations = PluginReaderAnnotations(
                    ink = listOf(PluginReaderColor(label = "红", rgb = "#E53935")),
                    highlighter = listOf(PluginReaderColor(label = "黄", rgb = "#FFC107")),
                    inkWidths = PluginReaderWidths(minPercent = 50, maxPercent = 200, defaultPercent = 100),
                ),
            ),
            files = emptyList(),
        )
        validatePackageManifest(manifest, supportedApi = 2)
        val runtime = manifest.toRuntimeManifest()
        assertTrue(runtime.isDeclarative)
        assertFalse(runtime.hasCodePages)
        assertNotNull(runtime.readerAssistant)
        assertNotNull(runtime.readerAnnotations)
        assertNull(runtime.apiVersionError(supportedApi = 2))

        // Requires at least one declarative extension.
        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(manifest.copy(declarative = PluginDeclarativePart()), supportedApi = 2)
        }
        // Cannot mix declarative with js.
        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(
                manifest.copy(js = PluginJsPart(entry = "plugin.mjs")),
                supportedApi = 2,
            )
        }
        // Widths require minAppVersionCode >= 107.
        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(manifest.copy(minAppVersionCode = 106), supportedApi = 2)
        }
    }

    @Test
    fun jsManifestValidationRejectsBadEntryRuntimeMixedTypesAndCapabilities() {
        validatePackageManifest(jsManifest(), supportedApi = 2)

        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(jsManifest(runtime = "js-v2"), supportedApi = 2)
        }
        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(jsManifest(entry = "../evil.mjs"), supportedApi = 2)
        }
        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(jsManifest(entry = "plugin.txt"), supportedApi = 2)
        }
        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(jsManifest(size = 0L), supportedApi = 2)
        }
        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(jsManifest(size = MAX_JS_BUNDLE_BYTES + 1), supportedApi = 2)
        }
        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(jsManifest(pages = emptyList(), tools = emptyList()), supportedApi = 2)
        }
        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(
                jsManifest().copy(web = PluginWebPart(startUrl = "https://example.com/")),
                supportedApi = 2,
            )
        }
        // Capability & domain limits and patterns.
        validatePackageManifest(jsManifest(requiredCapabilities = (1..96).map { "cap.c$it" }), supportedApi = 2)
        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(jsManifest(requiredCapabilities = (1..97).map { "cap.c$it" }), supportedApi = 2)
        }
        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(jsManifest(requiredCapabilities = listOf("Cap.Bad")), supportedApi = 2)
        }
        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(
                jsManifest(
                    requiredCapabilities = listOf("cap.storage"),
                    optionalCapabilities = listOf("cap.storage"),
                ),
                supportedApi = 2,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(jsManifest(httpDomains = (1..17).map { "d$it.example.com" }), supportedApi = 2)
        }
        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(jsManifest(httpDomains = listOf("*.com")), supportedApi = 2)
        }
        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(jsManifest(httpDomains = listOf("API.Example.com")), supportedApi = 2)
        }
        assertFailsWith<IllegalArgumentException> {
            validatePackageManifest(
                jsManifest(httpDomains = listOf("api.example.com", "api.example.com")),
                supportedApi = 2,
            )
        }
    }

    @Test
    fun apiVersionErrorMatchesPluginTypeRules() {
        assertNull(PluginManifest(id = "a.b", name = "Web", type = "web", versionCode = 1, apiVersion = 99).apiVersionError(2))
        assertNull(PluginManifest(id = "a.b", name = "WebUI", type = "web-ui", versionCode = 1, apiVersion = 99).apiVersionError(2))
        assertNull(PluginManifest(id = "a.b", name = "Decl", type = "declarative", versionCode = 1, apiVersion = 99).apiVersionError(2))
        assertNull(PluginManifest(id = "a.b", name = "Js", type = "js", versionCode = 1, apiVersion = 0, jsRuntime = SUPPORTED_JS_RUNTIME).apiVersionError(2))
        assertNotNull(PluginManifest(id = "a.b", name = "Js", type = "js", versionCode = 1, apiVersion = 2, jsRuntime = "js-v99").apiVersionError(2))
        assertNotNull(PluginManifest(id = "a.b", name = "Dex", type = "dex", versionCode = 1, apiVersion = 1).apiVersionError(2))
        assertNull(PluginManifest(id = "a.b", name = "Dex", type = "dex", versionCode = 1, apiVersion = 2).apiVersionError(2))
    }

    @Test
    fun installReviewDetectsNewSensitiveCapabilitiesMissingAndDegradedCaps() {
        val prevManifest = jsManifest(
            requiredCapabilities = listOf("cap.storage"),
            optionalCapabilities = listOf("cap.reminder"),
        ).toRuntimeManifest()
        val prevRecord = PluginRecord(
            id = prevManifest.id,
            versionCode = 1,
            versionName = "1.0.0",
            enabled = true,
            installedAt = 100L,
            manifest = prevManifest,
            grantedCapabilities = listOf("cap.storage"),
            deniedCapabilities = listOf("cap.reminder"),
            updateSource = "market",
        )
        val nextManifest = jsManifest(
            requiredCapabilities = listOf("cap.storage", "cap.http"),
            optionalCapabilities = listOf("cap.reminder", "cap.focus_quiet", "cap.calendar_draft"),
        ).copy(versionCode = 2, version = "2.0.0").toRuntimeManifest()

        val review = object : PluginInstallReview {
            override val manifest = nextManifest
            override val previousRecord = prevRecord
        }
        val sensitive = setOf("cap.http", "cap.reminder", "cap.focus_quiet")
        assertEquals(listOf("cap.http", "cap.focus_quiet"), review.newSensitiveCapabilities(sensitive))

        val supported = setOf("cap.storage", "cap.reminder", "cap.focus_quiet")
        assertEquals(listOf("cap.http"), review.missingRequiredCapabilities(supported))
        assertEquals(listOf("cap.calendar_draft"), review.degradedOptionalCapabilities(supported))

        val saved = review.installRecordWithCapabilities(
            signerSha256 = "b".repeat(64),
            installedAt = 200L,
            grantedCapabilities = listOf("cap.storage", "cap.storage", "cap.http"),
            deniedCapabilities = listOf("cap.http", "cap.reminder", "cap.focus_quiet"),
        )
        assertEquals(listOf("cap.storage", "cap.http"), saved.grantedCapabilities)
        assertEquals(listOf("cap.reminder", "cap.focus_quiet"), saved.deniedCapabilities)
        assertEquals("market", saved.updateSource)
        assertTrue(saved.enabled)
    }

    @Test
    fun installReviewCanonicalizesCapabilityAliases() {
        val prevManifest = jsManifest(
            requiredCapabilities = listOf("cap.back_handler"),
        ).toRuntimeManifest()
        val prevRecord = PluginRecord(
            id = prevManifest.id,
            versionCode = 1,
            versionName = "1.0.0",
            enabled = true,
            installedAt = 100L,
            manifest = prevManifest,
            grantedCapabilities = listOf("cap.back_handler"),
        )
        val upgradeReview = object : PluginInstallReview {
            override val manifest = jsManifest(
                requiredCapabilities = listOf("core.ui"),
                optionalCapabilities = listOf("cap.back_handler"),
            ).copy(versionCode = 2, version = "2.0.0").toRuntimeManifest()
            override val previousRecord = prevRecord
        }
        assertEquals(emptyList(), upgradeReview.newSensitiveCapabilities(setOf("core.ui")))
        assertEquals(emptyList(), upgradeReview.missingRequiredCapabilities(setOf("core.ui")))
        assertEquals(emptyList(), upgradeReview.degradedOptionalCapabilities(setOf("core.ui")))

        val freshReview = object : PluginInstallReview {
            override val manifest = jsManifest(
                requiredCapabilities = listOf("cap.back_handler", "core.ui"),
                optionalCapabilities = listOf("cap.back_handler"),
            ).toRuntimeManifest()
            override val previousRecord: PluginRecord? = null
        }
        assertEquals(listOf("core.ui"), freshReview.newSensitiveCapabilities(setOf("core.ui")))
        assertEquals(listOf("core.ui"), freshReview.newSensitiveCapabilities(setOf("cap.back_handler")))
        assertEquals(listOf("core.ui"), freshReview.missingRequiredCapabilities(emptySet()))
        assertEquals(listOf("core.ui"), freshReview.degradedOptionalCapabilities(emptySet()))
    }

    @Test
    fun registeredKmpToolsIncludesCompatibleJsPlugins() {
        val jsValid = PluginRecord(
            id = "top.dzhz.jstool",
            versionCode = 1,
            versionName = "1.0.0",
            enabled = true,
            toolsEnabled = true,
            manifest = jsManifest(id = "top.dzhz.jstool", tools = listOf(sampleTool("lookup"), sampleTool("off")))
                .toRuntimeManifest(),
            disabledTools = listOf("off"),
        )
        val jsBadRuntime = jsValid.copy(
            id = "top.dzhz.badjs",
            manifest = jsValid.manifest.copy(id = "top.dzhz.badjs", jsRuntime = "js-v0"),
        )
        val jsDisabledTools = jsValid.copy(id = "top.dzhz.notools", toolsEnabled = false)
        val declarative = jsValid.copy(
            id = "top.dzhz.decl",
            manifest = jsValid.manifest.copy(id = "top.dzhz.decl", type = "declarative"),
        )

        val registered = listOf(jsValid, jsBadRuntime, jsDisabledTools, declarative)
            .registeredKmpTools(hostVersion = 120, supportedApi = 2)
            .toList()
        assertEquals(1, registered.size)
        assertEquals("plugin_15_topDdzhzDjstool_lookup", registered.single().name)
    }
}
