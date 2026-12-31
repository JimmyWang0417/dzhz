package com.xjtu.toolbox.plugin

/** Declarative UI tree produced by a platform-neutral plugin page session. */
sealed interface PluginUiNode {
    data class Column(
        val children: List<PluginUiNode>,
        val spacingDp: Int = 8,
    ) : PluginUiNode

    data class Row(
        val children: List<PluginUiNode>,
        val spacingDp: Int = 8,
    ) : PluginUiNode

    data class Card(
        val title: String = "",
        val children: List<PluginUiNode>,
    ) : PluginUiNode

    data class Text(
        val value: String,
        val style: String = "body",
    ) : PluginUiNode

    data class Button(
        val id: String,
        val label: String,
        val enabled: Boolean = true,
        val primary: Boolean = false,
    ) : PluginUiNode

    data class ListItem(
        val id: String,
        val title: String,
        val subtitle: String = "",
        val trailing: String = "",
    ) : PluginUiNode

    data class Field(
        val id: String,
        val label: String,
        val value: String = "",
        val placeholder: String = "",
        val multiline: Boolean = false,
    ) : PluginUiNode

    data class Switch(
        val id: String,
        val label: String,
        val checked: Boolean,
        val enabled: Boolean = true,
    ) : PluginUiNode

    data class KeyValue(
        val label: String,
        val value: String,
    ) : PluginUiNode

    data class Progress(
        val label: String = "",
        val value: Float? = null,
    ) : PluginUiNode

    data class Badge(
        val label: String,
        val tone: String = "neutral",
    ) : PluginUiNode

    data object Divider : PluginUiNode

    data class Spacer(val heightDp: Int = 8) : PluginUiNode

    data class Loading(val label: String = "") : PluginUiNode

    data class Empty(
        val title: String,
        val message: String = "",
    ) : PluginUiNode
}

/** Active lifecycle handle for a rendered plugin page. */
interface PluginUiPageSession {
    val id: String
    fun render(): PluginUiNode
    fun onAction(actionId: String, value: String? = null)
    fun close()
}

/** Minimal tool descriptor visible to core without depending on data-layer validators. */
data class PluginToolCallTarget(
    val record: PluginRecord,
    val tool: PluginToolManifest,
) {
    val name: String get() = "plugin_${record.id.length}_${record.id.replace('.', 'D')}_${tool.name}"
}

/** Platform-neutral runtime provider seam for plugin pages and validated tool calls. */
interface PluginRuntimeProvider {
    val supportedTypes: Set<String>
    fun openPage(record: PluginRecord, pageId: String): PluginUiPageSession?
    fun executeTool(registered: PluginToolCallTarget, validatedArgs: String): String?
}

/** Capability resolved together with its owning plugin ID. */
data class ResolvedReaderExtension<T>(
    val pluginId: String,
    val extension: T,
)

/** Resolves reader extensions strictly by declared manifest capability. */
object PluginReaderExtensionSeam {
    private fun List<PluginRecord>.compatibleExtensions(
        hostVersion: Int,
        supportedApi: Int,
        brokenIds: Set<String>,
    ): Sequence<PluginRecord> = asSequence().filter { record ->
        val type = record.manifest.type
        record.enabled &&
            record.id !in brokenIds &&
            type in setOf("dex", "js", "declarative") &&
            (type != "dex" || record.manifest.apiVersion == supportedApi) &&
            (type != "js" || record.manifest.jsRuntime == JS_RUNTIME_PROTOCOL_V1) &&
            record.manifest.minAppVersionCode <= hostVersion
    }

    fun resolveReaderAssistant(
        records: List<PluginRecord>,
        hostVersion: Int,
        supportedApi: Int,
        brokenIds: Set<String> = emptySet(),
    ): ResolvedReaderExtension<PluginReaderAssistant>? =
        records.compatibleExtensions(hostVersion, supportedApi, brokenIds)
            .firstNotNullOfOrNull { record ->
                record.manifest.readerAssistant?.let { ResolvedReaderExtension(record.id, it) }
            }

    fun resolveReaderAnnotations(
        records: List<PluginRecord>,
        hostVersion: Int,
        supportedApi: Int,
        brokenIds: Set<String> = emptySet(),
    ): ResolvedReaderExtension<PluginReaderAnnotations>? =
        records.compatibleExtensions(hostVersion, supportedApi, brokenIds)
            .firstNotNullOfOrNull { record ->
                record.manifest.readerAnnotations?.let { ResolvedReaderExtension(record.id, it) }
            }
}
