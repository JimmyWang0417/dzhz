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
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class PluginWebUiTest {
    private val keys = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
    private val pubkey = Base64.getEncoder().encodeToString(keys.public.encoded)
    private val sampleScript = "function(theme){return Boolean(theme&&theme.background);}"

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

    private fun inspectArchive(bytes: ByteArray): InspectedPackage {
        val zip = BoundedZip(bytes, MAX_PACKAGE_ENTRIES, MAX_PACKAGE_BYTES, jvmZipCodec)
        return inspectPluginPackage(zip.names, supportedApi = 2) { name, consume ->
            zip.read(name, consume)
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    private fun sign(bytes: ByteArray): ByteArray =
        Signature.getInstance("SHA256withECDSA").run {
            initSign(keys.private)
            update(bytes)
            sign()
        }.let { Base64.getMimeEncoder().encode(it) }

    private fun webUiArchive(
        id: String,
        scriptPath: String = "ui/theme.js",
        script: String = sampleScript,
        version: Int = 1,
        minAppVersionCode: Int? = null,
    ): ByteArray {
        val scriptBytes = script.encodeToByteArray()
        val minHostField = minAppVersionCode?.let { ""","minAppVersionCode":$it""" }.orEmpty()
        val manifest = """
            {"id":"$id","name":"外观扩展","versionCode":$version,"type":"web-ui","pubkey":"$pubkey"$minHostField,
             "webUi":{"target":"$WEB_UI_SPORTS_RUN","script":"$scriptPath"},
             "files":[{"path":"$scriptPath","size":${scriptBytes.size},"sha256":"${sha256(scriptBytes)}"}]}
        """.trimIndent().encodeToByteArray()
        return testZip(
            mapOf(
                PACKAGE_MANIFEST_NAME to manifest,
                PACKAGE_SIGNATURE_NAME to sign(manifest),
                scriptPath to scriptBytes,
            ),
        )
    }

    private fun webArchive(id: String, version: Int = 1): ByteArray {
        val manifest = """
            {"id":"$id","name":"网页示例","versionCode":$version,"type":"web","pubkey":"$pubkey",
             "web":{"startUrl":"https://example.org/","origins":["https://example.org"]},
             "files":[]}
        """.trimIndent().encodeToByteArray()
        return testZip(
            mapOf(
                PACKAGE_MANIFEST_NAME to manifest,
                PACKAGE_SIGNATURE_NAME to sign(manifest),
            ),
        )
    }

    private fun readZipEntry(archiveBytes: ByteArray, path: String): ByteArray {
        val zip = BoundedZip(archiveBytes, MAX_PACKAGE_ENTRIES, MAX_PACKAGE_BYTES, jvmZipCodec)
        val out = ByteArrayOutputStream()
        zip.read(path) { chunk, count -> out.write(chunk, 0, count) }
        return out.toByteArray()
    }

    private class MemoryFiles : PluginFiles {
        val values = mutableMapOf<String, ByteArray>()
        override fun read(key: String, limit: Int): ByteArray? = values[key]?.copyOf()
        override fun replace(key: String, bytes: ByteArray) {
            values[key] = bytes.copyOf()
        }
        override fun remove(key: String) {
            values.remove(key)
        }
        override fun names(): List<String> = values.keys.toList()
    }

    private fun store(files: MemoryFiles, hostVersion: Int = 109): PluginArchiveStore = PluginArchiveStore(
        files = files,
        hostVersion = hostVersion,
        inspect = ::inspectArchive,
        unsupported = { if (it.isWeb || it.isWebUi) null else "unsupported" },
    )

    private fun webUiRecord(id: String, target: String = WEB_UI_SPORTS_RUN, enabled: Boolean = true): PluginRecord =
        PluginRecord(
            id = id,
            versionCode = 1,
            versionName = "1",
            enabled = enabled,
            manifest = PluginManifest(
                id = id,
                name = id,
                versionCode = 1,
                type = "web-ui",
                webUiTarget = target,
            ),
        )

    @Test
    fun withPluginEnabledIsExclusivePerWebUiTarget() {
        val a = webUiRecord("test.webui.a", WEB_UI_SPORTS_RUN, enabled = true)
        val b = webUiRecord("test.webui.b", WEB_UI_SPORTS_RUN, enabled = false)
        val otherTarget = webUiRecord("test.webui.other", "other-target", enabled = true)
        val regularWeb = PluginRecord(
            id = "test.web",
            versionCode = 1,
            versionName = "1",
            enabled = true,
            manifest = PluginManifest(id = "test.web", name = "web", versionCode = 1, type = "web"),
        )
        val initial = listOf(a, b, otherTarget, regularWeb)

        assertSame(initial, initial.withPluginEnabled("missing.id", true))

        val switched = initial.withPluginEnabled("test.webui.b", true)
        assertEquals(false, switched.single { it.id == "test.webui.a" }.enabled)
        assertEquals(true, switched.single { it.id == "test.webui.b" }.enabled)
        assertEquals(true, switched.single { it.id == "test.webui.other" }.enabled)
        assertEquals(true, switched.single { it.id == "test.web" }.enabled)

        val disabled = switched.withPluginEnabled("test.webui.b", false)
        assertEquals(false, disabled.single { it.id == "test.webui.a" }.enabled)
        assertEquals(false, disabled.single { it.id == "test.webui.b" }.enabled)

        val toggledWeb = switched.withPluginEnabled("test.web", true)
        assertEquals(true, toggledWeb.single { it.id == "test.webui.b" }.enabled)
    }

    @Test
    fun isWebUiTargetUrlEnforcesStrictSchemeAuthorityAndRawPath() {
        val valid = listOf(
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/index.html",
            "https://tyxylp.xjtu.edu.cn:443/bdlp_h5_fitness_test/view/h5xajt/run?foo=1#bar",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/?x=%2e",
        )
        for (url in valid) {
            assertTrue(isWebUiTargetUrl(WEB_UI_SPORTS_RUN, url), "expected valid: $url")
            assertFalse(isWebUiTargetUrl("unknown", url))
        }

        val invalid = listOf(
            "http://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/",
            "https://TYXYLP.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/",
            "https://tyxylp.xjtu.edu.cn:8443/bdlp_h5_fitness_test/view/h5xajt/",
            "https://tyxylp.xjtu.edu.cn:/bdlp_h5_fitness_test/view/h5xajt/",
            "https://evil.tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/",
            "https://user@tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/",
            "https://tyxylp.xjtu.edu.cn@evil.example/bdlp_h5_fitness_test/view/h5xajt/",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt",
            "https://tyxylp.xjtu.edu.cn",
            "https://tyxylp.xjtu.edu.cn?x=1",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/../other",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/./index.html",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/..",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/.",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/%2e%2e/other",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/%2E/index.html",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/a%2fb",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/a%2Fb",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/a%5cb",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/a%5Cb",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/a%00b",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/a%252eb",
            "https://tyxylp.xjtu.edu.cn\\@evil.example/bdlp_h5_fitness_test/view/h5xajt/",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/a b",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/a\nb",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/a\u0000b",
        )
        for (url in invalid) {
            assertFalse(isWebUiTargetUrl(WEB_UI_SPORTS_RUN, url), "expected invalid: $url")
        }
    }

    @Test
    fun buildInvocationFormatsThemeJsonAndGuardsOrigin() {
        val url = "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/index.html"
        val script = VerifiedWebUiScript("test.webui.a", WEB_UI_SPORTS_RUN, sampleScript)
        val invoked = script.buildInvocation(
            url = url,
            backgroundArgb = 0xFF0A1B2C.toInt(),
            foregroundArgb = 0x80FFFFFF.toInt(),
            primaryArgb = 0x0000000F,
            dark = true,
        )
        assertNotNull(invoked)
        assertTrue("location.protocol!=='https:'" in invoked)
        assertTrue("location.hostname!=='tyxylp.xjtu.edu.cn'" in invoked)
        assertTrue("(location.port&&location.port!=='443')" in invoked)
        assertTrue("!location.pathname.startsWith('/bdlp_h5_fitness_test/view/h5xajt/')" in invoked)
        assertTrue("try{return (($sampleScript)(" in invoked)
        assertTrue("))===true;}catch(e){return false;}" in invoked)

        val jsonStart = invoked.indexOf('{', invoked.indexOf(sampleScript) + sampleScript.length)
        val jsonEnd = invoked.indexOf('}', jsonStart) + 1
        val theme = Json.parseToJsonElement(invoked.substring(jsonStart, jsonEnd)).jsonObject
        assertEquals("#0a1b2c", theme["background"]!!.jsonPrimitive.content)
        assertEquals("#ffffff", theme["foreground"]!!.jsonPrimitive.content)
        assertEquals("#00000f", theme["primary"]!!.jsonPrimitive.content)
        assertEquals(true, theme["dark"]!!.jsonPrimitive.boolean)

        assertNull(script.buildInvocation("https://evil.example/", 0, 0, 0, false))
        assertNull(VerifiedWebUiScript("test.webui.a", WEB_UI_SPORTS_RUN, "   ").buildInvocation(url, 0, 0, 0, false))
        assertNull(VerifiedWebUiScript("test.webui.a", "other", sampleScript).buildInvocation(url, 0, 0, 0, false))
    }

    @Test
    fun storeSetEnabledAndToolTogglesPersistWithoutRelaxingUpdate() = runTest {
        val disk = MemoryFiles()
        val manager = store(disk)
        manager.commit(manager.prepare(webUiArchive("test.webui.a")))
        manager.commit(manager.prepare(webUiArchive("test.webui.b")))
        manager.commit(manager.prepare(webArchive("test.web")))

        manager.setEnabled("test.webui.b", true)
        assertFalse(manager.records.value.single { it.id == "test.webui.a" }.enabled)
        assertTrue(manager.records.value.single { it.id == "test.webui.b" }.enabled)
        assertTrue(manager.records.value.single { it.id == "test.web" }.enabled)
        assertFailsWith<IllegalStateException> { manager.setEnabled("missing.id", true) }

        manager.setToolsEnabled("test.web", true)
        manager.setToolEnabled("test.web", "alpha", false)
        manager.setToolEnabled("test.web", "alpha", false)
        manager.setToolEnabled("test.web", "beta", false)
        manager.setToolEnabled("test.web", "alpha", true)

        assertFailsWith<IllegalArgumentException> {
            manager.update("test.web") { it.copy(toolsEnabled = false) }
        }
        assertFailsWith<IllegalArgumentException> {
            manager.update("test.web") { it.copy(disabledTools = emptyList()) }
        }

        val restarted = store(disk)
        restarted.refresh()
        assertFalse(restarted.records.value.single { it.id == "test.webui.a" }.enabled)
        assertTrue(restarted.records.value.single { it.id == "test.webui.b" }.enabled)
        val web = restarted.records.value.single { it.id == "test.web" }
        assertTrue(web.toolsEnabled)
        assertEquals(listOf("beta"), web.disabledTools)
    }

    @Test
    fun readVerifiedWebUiChecksStateAmbiguityHashPathAndCancellation() = runTest {
        val disk = MemoryFiles()
        val manager = store(disk)
        val bytesA = webUiArchive("test.webui.a")
        val bytesB = webUiArchive("test.webui.b", script = "function(){return true;}")
        manager.commit(manager.prepare(bytesA))
        assertNull(manager.readVerifiedWebUi(WEB_UI_SPORTS_RUN, ::readZipEntry))

        manager.setEnabled("test.webui.a", true)
        val loaded = manager.readVerifiedWebUi(WEB_UI_SPORTS_RUN, ::readZipEntry)
        assertEquals(VerifiedWebUiScript("test.webui.a", WEB_UI_SPORTS_RUN, sampleScript), loaded)

        assertNull(manager.readVerifiedWebUi(WEB_UI_SPORTS_RUN) { _, _ -> "tampered".encodeToByteArray() })
        assertNull(manager.readVerifiedWebUi(WEB_UI_SPORTS_RUN) { _, _ ->
            sampleScript.replace("t", "T").encodeToByteArray()
        })

        assertFailsWith<CancellationException> {
            manager.readVerifiedWebUi(WEB_UI_SPORTS_RUN) { _, _ -> throw CancellationException("stop") }
        }

        manager.setEnabled("test.webui.a", false)
        assertNull(manager.readVerifiedWebUi(WEB_UI_SPORTS_RUN, ::readZipEntry))

        manager.setEnabled("test.webui.a", true)
        manager.commit(manager.prepare(bytesB))
        val ambiguous = manager.records.value.map { it.copy(enabled = true) }
        disk.values["registry.json"] = AppJson.encodeToString(
            PluginRegistryFile.serializer(),
            PluginRegistryFile(ambiguous),
        ).encodeToByteArray()
        assertNull(store(disk).readVerifiedWebUi(WEB_UI_SPORTS_RUN, ::readZipEntry))

        val badPathRecord = manager.records.value.single { it.id == "test.webui.a" }.let { record ->
            record.copy(
                enabled = true,
                manifest = record.manifest.copy(
                    webUiScript = record.manifest.webUiScript!!.copy(path = "../evil.js"),
                ),
            )
        }
        val badPathDisk = MemoryFiles().apply {
            values["test.webui.a-1.zip"] = bytesA
            values["registry.json"] = AppJson.encodeToString(
                PluginRegistryFile.serializer(),
                PluginRegistryFile(listOf(badPathRecord)),
            ).encodeToByteArray()
        }
        assertNull(store(badPathDisk).readVerifiedWebUi(WEB_UI_SPORTS_RUN, ::readZipEntry))

        val tamperedBytes = bytesA.copyOf().also { buf ->
            val needle = "function".encodeToByteArray()
            val idx = buf.indices.first { i ->
                i + needle.size <= buf.size && needle.indices.all { j -> buf[i + j] == needle[j] }
            }
            buf[idx] = 'F'.code.toByte()
        }
        val tamperedDisk = MemoryFiles().apply {
            values["test.webui.a-1.zip"] = tamperedBytes
            values["registry.json"] = AppJson.encodeToString(
                PluginRegistryFile.serializer(),
                PluginRegistryFile(listOf(manager.records.value.single { it.id == "test.webui.a" }.copy(enabled = true))),
            ).encodeToByteArray()
        }
        assertNull(store(tamperedDisk).readVerifiedWebUi(WEB_UI_SPORTS_RUN, ::readZipEntry))

        val validRegistry = Json.parseToJsonElement(disk.values.getValue("registry.json").decodeToString()) as JsonObject
        assertTrue("plugins" in validRegistry)
    }

    @Test
    fun persistedWebUiRejectsIncompatibleHostVersionAndJsGuardBlocksEncodedPaths() = runTest {
        val script = VerifiedWebUiScript("test.webui.a", WEB_UI_SPORTS_RUN, sampleScript)
        val invocation = script.buildInvocation(
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/index.html",
            0x112233,
            0x445566,
            0x778899,
            dark = false,
        )
        assertTrue(invocation!!.contains("/%(?:2e|2f|5c|00|25)/i.test(location.pathname)"))

        val disk = MemoryFiles()
        val archive = webUiArchive("test.webui.minhost", minAppVersionCode = 110)
        val manager110 = store(disk, hostVersion = 110)
        manager110.commit(manager110.prepare(archive))
        manager110.setEnabled("test.webui.minhost", true)
        assertEquals(
            VerifiedWebUiScript("test.webui.minhost", WEB_UI_SPORTS_RUN, sampleScript),
            manager110.readVerifiedWebUi(WEB_UI_SPORTS_RUN, ::readZipEntry),
        )
        assertNull(store(disk, hostVersion = 109).readVerifiedWebUi(WEB_UI_SPORTS_RUN, ::readZipEntry))
    }
}
