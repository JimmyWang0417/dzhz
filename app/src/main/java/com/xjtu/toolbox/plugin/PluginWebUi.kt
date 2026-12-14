package com.xjtu.toolbox.plugin

import java.io.File
import java.io.DataInputStream
import java.net.URI
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal const val WEB_UI_SPORTS_RUN = "sports-run"
internal const val MAX_WEB_UI_SCRIPT_BYTES = 512L * 1024

/** A page keeps this verified snapshot until it closes; toggles never reload an active run. */
internal data class PluginWebUi(val id: String, val source: String) {
    fun script(url: String, background: Int, foreground: Int, primary: Int, dark: Boolean): String? {
        if (!isSportsRunUiUrl(url)) return null
        val theme = buildJsonObject {
            put("background", hex(background))
            put("foreground", hex(foreground))
            put("primary", hex(primary))
            put("dark", dark)
        }
        return """
            (function(){
              if(location.protocol!=='https:'||location.hostname!=='tyxylp.xjtu.edu.cn'||
                (location.port&&location.port!=='443')||
                !location.pathname.startsWith('/bdlp_h5_fitness_test/view/h5xajt/'))return false;
              try{return (($source)($theme))===true;}catch(e){return false;}
            })();
        """.trimIndent()
    }

    private fun hex(value: Int) = "#%06x".format(value and 0xffffff)
}

internal fun isSportsRunUiUrl(url: String): Boolean = runCatching {
    val uri = URI(url)
    uri.scheme == "https" && uri.host == "tyxylp.xjtu.edu.cn" &&
        uri.port in listOf(-1, 443) && uri.rawUserInfo == null &&
        uri.path.startsWith("/bdlp_h5_fitness_test/view/h5xajt/") &&
        uri.rawPath == uri.path && uri.path.split('/').none { it == "." || it == ".." }
}.getOrDefault(false)

/** Missing, disabled, ambiguous or modified packages fall back to the school page. */
internal fun readSportsRunUi(records: List<PluginRecord>, root: File): PluginWebUi? = runCatching {
    val record = records.singleOrNull {
        it.enabled && it.manifest.isWebUi && it.manifest.webUiTarget == WEB_UI_SPORTS_RUN
    } ?: return null
    require(record.signerSha256.matches(HEX_SHA256_PATTERN))
    val declared = requireNotNull(record.manifest.webUiScript)
    require(PluginPackages.isSafePath(record.root) && PluginPackages.isSafePath(declared.path))
    require(declared.size in 1..MAX_WEB_UI_SCRIPT_BYTES && HEX_SHA256_PATTERN.matches(declared.sha256))
    val base = root.canonicalFile
    val packageDir = File(base, record.root).canonicalFile
    val file = File(packageDir, declared.path).canonicalFile
    require(packageDir.toPath().startsWith(base.toPath()) &&
        file.toPath().startsWith(packageDir.toPath()) && file.length() == declared.size)
    val bytes = ByteArray(declared.size.toInt())
    DataInputStream(file.inputStream()).use {
        it.readFully(bytes)
        require(it.read() == -1)
    }
    require(bytes.size.toLong() == declared.size && PluginPackages.sha256Hex(bytes) == declared.sha256)
    PluginWebUi(record.id, bytes.toString(Charsets.UTF_8))
}.getOrNull()

/** Enabling an appearance extension selects it exclusively for that target. */
internal fun List<PluginRecord>.withPluginEnabled(id: String, enabled: Boolean): List<PluginRecord> {
    val selected = firstOrNull { it.id == id } ?: return this
    return map { record ->
        when {
            record.id == id -> record.copy(enabled = enabled)
            enabled && selected.manifest.isWebUi && record.manifest.isWebUi &&
                selected.manifest.webUiTarget == record.manifest.webUiTarget -> record.copy(enabled = false)
            else -> record
        }
    }
}
