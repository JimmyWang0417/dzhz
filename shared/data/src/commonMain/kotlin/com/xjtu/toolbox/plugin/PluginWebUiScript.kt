package com.xjtu.toolbox.plugin

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val SPORTS_RUN_HOST = "tyxylp.xjtu.edu.cn"
private const val SPORTS_RUN_HOST_WITH_PORT = "tyxylp.xjtu.edu.cn:443"
private const val SPORTS_RUN_PATH_PREFIX = "/bdlp_h5_fitness_test/view/h5xajt/"
private val FORBIDDEN_ENCODED_SEQUENCES = listOf("%2e", "%2f", "%5c", "%00", "%25")

/** Enabling a web-ui extension selects it exclusively for that target. */
fun List<PluginRecord>.withPluginEnabled(id: String, enabled: Boolean): List<PluginRecord> {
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

/** Pure-KMP URL validation for supported web-ui targets. */
fun isWebUiTargetUrl(target: String, url: String): Boolean {
    if (target != WEB_UI_SPORTS_RUN) return false
    if (!url.startsWith("https://")) return false
    if (url.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return false

    val afterScheme = url.substring("https://".length)
    val authorityEnd = afterScheme.indexOfFirst { it == '/' || it == '?' || it == '#' }
        .let { if (it < 0) afterScheme.length else it }
    val authority = afterScheme.substring(0, authorityEnd)
    if ('@' in authority) return false
    if (authority != SPORTS_RUN_HOST && authority != SPORTS_RUN_HOST_WITH_PORT) return false

    if (authorityEnd >= afterScheme.length || afterScheme[authorityEnd] != '/') return false
    val pathStart = authorityEnd
    val pathEnd = afterScheme.indexOfAny(charArrayOf('?', '#'), startIndex = pathStart)
        .let { if (it < 0) afterScheme.length else it }
    val rawPath = afterScheme.substring(pathStart, pathEnd)
    if (!rawPath.startsWith(SPORTS_RUN_PATH_PREFIX)) return false

    val lowerPath = rawPath.lowercase()
    if (FORBIDDEN_ENCODED_SEQUENCES.any { it in lowerPath }) return false
    if (rawPath.split('/').any { it == "." || it == ".." }) return false
    return true
}

/** Verified web-ui script snapshot captured before injection into the target page. */
data class VerifiedWebUiScript(
    val id: String,
    val target: String,
    val source: String,
) {
    fun buildInvocation(
        url: String,
        backgroundArgb: Int,
        foregroundArgb: Int,
        primaryArgb: Int,
        dark: Boolean,
    ): String? {
        if (source.isBlank() || !isWebUiTargetUrl(target, url)) return null
        if (target != WEB_UI_SPORTS_RUN) return null
        val theme = buildJsonObject {
            put("background", formatRgbHex(backgroundArgb))
            put("foreground", formatRgbHex(foregroundArgb))
            put("primary", formatRgbHex(primaryArgb))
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
}

private fun formatRgbHex(value: Int): String =
    "#" + (value and 0xffffff).toString(16).padStart(6, '0')
