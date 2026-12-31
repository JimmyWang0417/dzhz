package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.plugin.api.UiAlign
import com.xjtu.toolbox.plugin.api.UiBadgeNode
import com.xjtu.toolbox.plugin.api.UiBadgeTone
import com.xjtu.toolbox.plugin.api.UiButtonNode
import com.xjtu.toolbox.plugin.api.UiButtonStyle
import com.xjtu.toolbox.plugin.api.UiCardNode
import com.xjtu.toolbox.plugin.api.UiCollapsibleNode
import com.xjtu.toolbox.plugin.api.UiColumnNode
import com.xjtu.toolbox.plugin.api.UiConfirmActionNode
import com.xjtu.toolbox.plugin.api.UiCountdownNode
import com.xjtu.toolbox.plugin.api.UiDebouncedFieldNode
import com.xjtu.toolbox.plugin.api.UiDividerNode
import com.xjtu.toolbox.plugin.api.UiEmptyNode
import com.xjtu.toolbox.plugin.api.UiFieldNode
import com.xjtu.toolbox.plugin.api.UiFillWidthNode
import com.xjtu.toolbox.plugin.api.UiFlowRowNode
import com.xjtu.toolbox.plugin.api.UiGridNode
import com.xjtu.toolbox.plugin.api.UiIconButtonNode
import com.xjtu.toolbox.plugin.api.UiIconNode
import com.xjtu.toolbox.plugin.api.UiImageNode
import com.xjtu.toolbox.plugin.api.UiKeyValueNode
import com.xjtu.toolbox.plugin.api.UiKeyedNode
import com.xjtu.toolbox.plugin.api.UiListItemNode
import com.xjtu.toolbox.plugin.api.UiLoadingNode
import com.xjtu.toolbox.plugin.api.UiNode
import com.xjtu.toolbox.plugin.api.UiOption
import com.xjtu.toolbox.plugin.api.UiProgressNode
import com.xjtu.toolbox.plugin.api.UiRichTextNode
import com.xjtu.toolbox.plugin.api.UiRowNode
import com.xjtu.toolbox.plugin.api.UiScrollRowNode
import com.xjtu.toolbox.plugin.api.UiSelectNode
import com.xjtu.toolbox.plugin.api.UiSliderNode
import com.xjtu.toolbox.plugin.api.UiSpacerNode
import com.xjtu.toolbox.plugin.api.UiSwitchNode
import com.xjtu.toolbox.plugin.api.UiTextColor
import com.xjtu.toolbox.plugin.api.UiTextNode
import com.xjtu.toolbox.plugin.api.UiTextSpan
import com.xjtu.toolbox.plugin.api.UiTextStyle
import com.xjtu.toolbox.plugin.api.UiWeightNode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * [UiNode] 树的跨边界 JSON 编解码器。
 *
 * 用于插件进程 / Wasm / HarmonyOS 等不直接共享对象引用的场景，无损序列化全部 31 种节点，
 * 并在编码和解码两端强制校验深度与节点数量上限。
 */
object UiNodeWireCodec {
    const val MAX_UI_TREE_DEPTH: Int = 24
    const val MAX_UI_TREE_NODES: Int = 2000
    const val MAX_UI_TREE_JSON_BYTES: Int = 512 * 1024
    const val MAX_UI_JSON_NESTING_DEPTH: Int = 64
    const val MAX_UI_RICH_TEXT_SPANS: Int = 200
    const val MAX_UI_SELECT_OPTIONS: Int = 200

    private val jsonFormat = Json { encodeDefaults = true }
    private val defaultLoadingText: String = UiLoadingNode().text

    fun encode(node: UiNode): JsonObject = encodeNode(node, depth = 1, guard = TreeGuard())

    fun encodeToString(node: UiNode): String {
        val encoded = jsonFormat.encodeToString(JsonObject.serializer(), encode(node))
        checkJsonSize(encoded)
        return encoded
    }

    fun decode(element: JsonObject, strict: Boolean = false): UiNode =
        decodeNode(element, depth = 1, guard = TreeGuard(), strict = strict)

    fun decodeFromString(json: String, strict: Boolean = false): UiNode {
        checkJsonLimitsBeforeParse(json)
        val parsed = jsonFormat.parseToJsonElement(json)
        if (parsed !is JsonObject) {
            throw IllegalArgumentException("UI tree JSON root must be an object")
        }
        return decode(parsed, strict = strict)
    }

    private fun checkJsonLimitsBeforeParse(json: String) {
        checkJsonSize(json)
        checkJsonNestingDepth(json)
    }

    private fun checkJsonSize(json: String) {
        if (json.length > MAX_UI_TREE_JSON_BYTES) {
            throw IllegalArgumentException(
                "UI tree JSON length ${json.length} exceeds limit $MAX_UI_TREE_JSON_BYTES bytes",
            )
        }
        val bytes = utf8ByteCountUpToLimit(json)
        if (bytes > MAX_UI_TREE_JSON_BYTES) {
            throw IllegalArgumentException(
                "UI tree JSON size exceeds limit $MAX_UI_TREE_JSON_BYTES bytes",
            )
        }
    }

    private fun utf8ByteCountUpToLimit(text: String): Int {
        var bytes = 0
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                ch.code <= 0x7F -> bytes += 1
                ch.code <= 0x7FF -> bytes += 2
                ch.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate() -> {
                    bytes += 4
                    i++
                }
                else -> bytes += 3
            }
            if (bytes > MAX_UI_TREE_JSON_BYTES) return bytes
            i++
        }
        return bytes
    }

    private fun checkJsonNestingDepth(json: String) {
        var depth = 0
        var inString = false
        var escaped = false
        for (ch in json) {
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{', '[' -> {
                        depth++
                        if (depth > MAX_UI_JSON_NESTING_DEPTH) {
                            throw IllegalArgumentException(
                                "UI tree JSON nesting depth exceeds limit $MAX_UI_JSON_NESTING_DEPTH",
                            )
                        }
                    }
                    '}', ']' -> if (depth > 0) depth--
                }
            }
        }
    }

    private fun checkSpansLimit(count: Int) {
        if (count > MAX_UI_RICH_TEXT_SPANS) {
            throw IllegalArgumentException(
                "UI rich_text spans count $count exceeds limit $MAX_UI_RICH_TEXT_SPANS",
            )
        }
    }

    private fun checkOptionsLimit(count: Int) {
        if (count > MAX_UI_SELECT_OPTIONS) {
            throw IllegalArgumentException(
                "UI select options count $count exceeds limit $MAX_UI_SELECT_OPTIONS",
            )
        }
    }

    private class TreeGuard {
        private var count: Int = 0

        fun enter(depth: Int) {
            if (depth > MAX_UI_TREE_DEPTH) {
                throw IllegalArgumentException("UI tree depth $depth exceeds limit $MAX_UI_TREE_DEPTH")
            }
            count++
            if (count > MAX_UI_TREE_NODES) {
                throw IllegalArgumentException("UI tree node count exceeds limit $MAX_UI_TREE_NODES")
            }
        }
    }

    private fun encodeNode(node: UiNode, depth: Int, guard: TreeGuard): JsonObject {
        guard.enter(depth)
        val nextDepth = depth + 1
        return when (node) {
            is UiColumnNode -> buildJsonObject {
                put("type", "column")
                put("children", encodeChildren(node.children, nextDepth, guard))
                put("spacingDp", node.spacingDp)
                put("alignment", node.alignment.name)
            }

            is UiRowNode -> buildJsonObject {
                put("type", "row")
                put("children", encodeChildren(node.children, nextDepth, guard))
                put("spacingDp", node.spacingDp)
                put("horizontal", node.horizontal.name)
                put("vertical", node.vertical.name)
            }

            is UiFillWidthNode -> buildJsonObject {
                put("type", "fill_width")
                put("child", encodeNode(node.child, nextDepth, guard))
            }

            is UiTextNode -> buildJsonObject {
                put("type", "text")
                put("text", node.text)
                put("style", node.style.name)
                put("secondary", node.secondary)
                put("maxLines", node.maxLines)
                if (node.color != null) put("color", node.color.name)
                if (node.argb != null) put("argb", node.argb)
                put("bold", node.bold)
                put("italic", node.italic)
                put("underline", node.underline)
                put("strikeThrough", node.strikeThrough)
                put("actionId", node.actionId)
            }

            is UiRichTextNode -> {
                checkSpansLimit(node.spans.size)
                buildJsonObject {
                    put("type", "rich_text")
                    put(
                        "spans",
                        buildJsonArray {
                            node.spans.forEach { span ->
                                add(
                                    buildJsonObject {
                                        put("text", span.text)
                                        if (span.color != null) put("color", span.color.name)
                                        if (span.argb != null) put("argb", span.argb)
                                        put("bold", span.bold)
                                        put("italic", span.italic)
                                        put("underline", span.underline)
                                        put("strikeThrough", span.strikeThrough)
                                        put("actionId", span.actionId)
                                    },
                                )
                            }
                        },
                    )
                    put("style", node.style.name)
                }
            }

            is UiCardNode -> buildJsonObject {
                put("type", "card")
                put("child", encodeNode(node.child, nextDepth, guard))
                put("actionId", node.actionId)
                put("paddingDp", node.paddingDp)
            }

            is UiButtonNode -> buildJsonObject {
                put("type", "button")
                put("label", node.label)
                put("actionId", node.actionId)
                put("style", node.style.name)
                put("enabled", node.enabled)
                put("fillWidth", node.fillWidth)
            }

            is UiSwitchNode -> buildJsonObject {
                put("type", "switch")
                put("label", node.label)
                put("checked", node.checked)
                put("actionId", node.actionId)
                put("summary", node.summary)
                put("enabled", node.enabled)
            }

            is UiKeyValueNode -> buildJsonObject {
                put("type", "key_value")
                put("label", node.label)
                put("value", node.value)
                put("secondary", node.secondary)
            }

            is UiProgressNode -> buildJsonObject {
                put("type", "progress")
                put("value", node.value)
                put("label", node.label)
            }

            is UiGridNode -> buildJsonObject {
                put("type", "grid")
                put("columns", node.columns)
                put("children", encodeChildren(node.children, nextDepth, guard))
            }

            is UiWeightNode -> buildJsonObject {
                put("type", "weight")
                put("weight", node.weight)
                put("child", encodeNode(node.child, nextDepth, guard))
            }

            is UiScrollRowNode -> buildJsonObject {
                put("type", "scroll_row")
                put("children", encodeChildren(node.children, nextDepth, guard))
                put("spacingDp", node.spacingDp)
            }

            is UiFlowRowNode -> buildJsonObject {
                put("type", "flow_row")
                put("children", encodeChildren(node.children, nextDepth, guard))
                put("spacingDp", node.spacingDp)
            }

            is UiBadgeNode -> buildJsonObject {
                put("type", "badge")
                put("text", node.text)
                put("tone", node.tone.name)
            }

            is UiListItemNode -> buildJsonObject {
                put("type", "list_item")
                put("title", node.title)
                put("subtitle", node.subtitle)
                put("trailing", node.trailing)
                put("actionId", node.actionId)
            }

            is UiFieldNode -> buildJsonObject {
                put("type", "field")
                put("label", node.label)
                put("value", node.value)
                put("actionId", node.actionId)
                put("hint", node.hint)
            }

            is UiImageNode -> buildJsonObject {
                put("type", "image")
                put("url", node.url)
                put("heightDp", node.heightDp)
            }

            is UiIconNode -> buildJsonObject {
                put("type", "icon")
                put("name", node.name)
                put("sizeDp", node.sizeDp)
            }

            is UiIconButtonNode -> buildJsonObject {
                put("type", "icon_button")
                put("name", node.name)
                put("actionId", node.actionId)
                put("enabled", node.enabled)
                put("sizeDp", node.sizeDp)
                put("description", node.description)
            }

            is UiSelectNode -> {
                checkOptionsLimit(node.options.size)
                buildJsonObject {
                    put("type", "select")
                    put("label", node.label)
                    put("value", node.value)
                    put(
                        "options",
                        buildJsonArray {
                            node.options.forEach { option ->
                                add(
                                    buildJsonObject {
                                        put("key", option.key)
                                        put("label", option.label)
                                    },
                                )
                            }
                        },
                    )
                    put("actionId", node.actionId)
                    put("summary", node.summary)
                }
            }

            is UiDividerNode -> buildJsonObject {
                put("type", "divider")
            }

            is UiSpacerNode -> buildJsonObject {
                put("type", "spacer")
                put("heightDp", node.heightDp)
            }

            is UiLoadingNode -> buildJsonObject {
                put("type", "loading")
                put("text", node.text)
            }

            is UiEmptyNode -> buildJsonObject {
                put("type", "empty")
                put("title", node.title)
                put("subtitle", node.subtitle)
            }

            is UiCountdownNode -> buildJsonObject {
                put("type", "countdown")
                put("endsAtMs", node.endsAtMs)
                put("durationMs", node.durationMs)
                if (node.pausedRemainingMs != null) put("pausedRemainingMs", node.pausedRemainingMs)
                put("label", node.label)
                put("countUp", node.countUp)
                put("showProgress", node.showProgress)
                put("dueActionId", node.dueActionId)
            }

            is UiDebouncedFieldNode -> buildJsonObject {
                put("type", "debounced_field")
                put("label", node.label)
                put("value", node.value)
                put("actionId", node.actionId)
                put("hint", node.hint)
                put("debounceMs", node.debounceMs)
                put("submitActionId", node.submitActionId)
                put("secret", node.secret)
                put("multiline", node.multiline)
            }

            is UiCollapsibleNode -> buildJsonObject {
                put("type", "collapsible")
                put("title", node.title)
                put("child", encodeNode(node.child, nextDepth, guard))
                put("summary", node.summary)
                put("expandedByDefault", node.expandedByDefault)
            }

            is UiConfirmActionNode -> buildJsonObject {
                put("type", "confirm_action")
                put("child", encodeNode(node.child, nextDepth, guard))
                put("actionId", node.actionId)
                put("title", node.title)
                put("message", node.message)
                put("confirmLabel", node.confirmLabel)
                put("destructive", node.destructive)
            }

            is UiKeyedNode -> buildJsonObject {
                put("type", "keyed")
                put("key", node.key)
                put("child", encodeNode(node.child, nextDepth, guard))
            }

            is UiSliderNode -> buildJsonObject {
                put("type", "slider")
                put("label", node.label)
                put("value", node.value)
                put("min", node.min)
                put("max", node.max)
                put("step", node.step)
                put("actionId", node.actionId)
                put("unit", node.unit)
                put("enabled", node.enabled)
            }
        }
    }

    private fun encodeChildren(children: List<UiNode>, depth: Int, guard: TreeGuard): JsonArray =
        buildJsonArray {
            children.forEach { add(encodeNode(it, depth, guard)) }
        }

    private fun decodeNode(
        element: JsonObject,
        depth: Int,
        guard: TreeGuard,
        strict: Boolean,
    ): UiNode {
        guard.enter(depth)
        val nextDepth = depth + 1
        val type = element.stringOrNull("type")
        return when (type) {
            "column" -> UiColumnNode(
                children = element.decodeChildren("children", nextDepth, guard, strict),
                spacingDp = element.intOrDefault("spacingDp", 12),
                alignment = element.enumOrDefault("alignment", UiAlign.Start, UiAlign.entries, strict),
            )

            "row" -> UiRowNode(
                children = element.decodeChildren("children", nextDepth, guard, strict),
                spacingDp = element.intOrDefault("spacingDp", 8),
                horizontal = element.enumOrDefault("horizontal", UiAlign.Start, UiAlign.entries, strict),
                vertical = element.enumOrDefault("vertical", UiAlign.Center, UiAlign.entries, strict),
            )

            "fill_width" -> UiFillWidthNode(
                child = element.decodeChild("child", nextDepth, guard, strict),
            )

            "text" -> UiTextNode(
                text = element.stringOrDefault("text"),
                style = element.enumOrDefault("style", UiTextStyle.Body, UiTextStyle.entries, strict),
                secondary = element.booleanOrDefault("secondary", false),
                maxLines = element.intOrDefault("maxLines", 0),
                color = element.nullableEnumOrDefault("color", UiTextColor.entries, strict),
                argb = element.intOrNull("argb"),
                bold = element.booleanOrDefault("bold", false),
                italic = element.booleanOrDefault("italic", false),
                underline = element.booleanOrDefault("underline", false),
                strikeThrough = element.booleanOrDefault("strikeThrough", false),
                actionId = element.stringOrDefault("actionId"),
            )

            "rich_text" -> {
                val rawSpans = element.arrayOrEmpty("spans", strict)
                checkSpansLimit(rawSpans.size)
                UiRichTextNode(
                    spans = rawSpans.mapNotNull { item ->
                        val obj = item as? JsonObject ?: if (strict) {
                            throw IllegalArgumentException("Expected JsonObject span in rich_text")
                        } else {
                            return@mapNotNull null
                        }
                        UiTextSpan(
                            text = obj.stringOrDefault("text"),
                            color = obj.nullableEnumOrDefault("color", UiTextColor.entries, strict),
                            argb = obj.intOrNull("argb"),
                            bold = obj.booleanOrDefault("bold", false),
                            italic = obj.booleanOrDefault("italic", false),
                            underline = obj.booleanOrDefault("underline", false),
                            strikeThrough = obj.booleanOrDefault("strikeThrough", false),
                            actionId = obj.stringOrDefault("actionId"),
                        )
                    },
                    style = element.enumOrDefault("style", UiTextStyle.Body, UiTextStyle.entries, strict),
                )
            }

            "card" -> UiCardNode(
                child = element.decodeChild("child", nextDepth, guard, strict),
                actionId = element.stringOrDefault("actionId"),
                paddingDp = element.intOrDefault("paddingDp", 16),
            )

            "button" -> UiButtonNode(
                label = element.stringOrDefault("label"),
                actionId = element.stringOrDefault("actionId"),
                style = element.enumOrDefault("style", UiButtonStyle.Filled, UiButtonStyle.entries, strict),
                enabled = element.booleanOrDefault("enabled", true),
                fillWidth = element.booleanOrDefault("fillWidth", false),
            )

            "switch" -> UiSwitchNode(
                label = element.stringOrDefault("label"),
                checked = element.booleanOrDefault("checked", false),
                actionId = element.stringOrDefault("actionId"),
                summary = element.stringOrDefault("summary"),
                enabled = element.booleanOrDefault("enabled", true),
            )

            "key_value" -> UiKeyValueNode(
                label = element.stringOrDefault("label"),
                value = element.stringOrDefault("value"),
                secondary = element.booleanOrDefault("secondary", false),
            )

            "progress" -> UiProgressNode(
                value = element.floatOrDefault("value", 0f),
                label = element.stringOrDefault("label"),
            )

            "grid" -> UiGridNode(
                columns = element.intOrDefault("columns", 2),
                children = element.decodeChildren("children", nextDepth, guard, strict),
            )

            "weight" -> UiWeightNode(
                weight = element.floatOrDefault("weight", 1f),
                child = element.decodeChild("child", nextDepth, guard, strict),
            )

            "scroll_row" -> UiScrollRowNode(
                children = element.decodeChildren("children", nextDepth, guard, strict),
                spacingDp = element.intOrDefault("spacingDp", 8),
            )

            "flow_row" -> UiFlowRowNode(
                children = element.decodeChildren("children", nextDepth, guard, strict),
                spacingDp = element.intOrDefault("spacingDp", 8),
            )

            "badge" -> UiBadgeNode(
                text = element.stringOrDefault("text"),
                tone = element.enumOrDefault("tone", UiBadgeTone.Neutral, UiBadgeTone.entries, strict),
            )

            "list_item" -> UiListItemNode(
                title = element.stringOrDefault("title"),
                subtitle = element.stringOrDefault("subtitle"),
                trailing = element.stringOrDefault("trailing"),
                actionId = element.stringOrDefault("actionId"),
            )

            "field" -> UiFieldNode(
                label = element.stringOrDefault("label"),
                value = element.stringOrDefault("value"),
                actionId = element.stringOrDefault("actionId"),
                hint = element.stringOrDefault("hint"),
            )

            "image" -> UiImageNode(
                url = element.stringOrDefault("url"),
                heightDp = element.intOrDefault("heightDp", 160),
            )

            "icon" -> UiIconNode(
                name = element.stringOrDefault("name"),
                sizeDp = element.intOrDefault("sizeDp", 24),
            )

            "icon_button" -> UiIconButtonNode(
                name = element.stringOrDefault("name"),
                actionId = element.stringOrDefault("actionId"),
                enabled = element.booleanOrDefault("enabled", true),
                sizeDp = element.intOrDefault("sizeDp", 22),
                description = element.stringOrDefault("description"),
            )

            "select" -> {
                val rawOptions = element.arrayOrEmpty("options", strict)
                checkOptionsLimit(rawOptions.size)
                UiSelectNode(
                    label = element.stringOrDefault("label"),
                    value = element.stringOrDefault("value"),
                    options = rawOptions.mapNotNull { item ->
                        val obj = item as? JsonObject ?: if (strict) {
                            throw IllegalArgumentException("Expected JsonObject option in select")
                        } else {
                            return@mapNotNull null
                        }
                        UiOption(
                            key = obj.stringOrDefault("key"),
                            label = obj.stringOrDefault("label"),
                        )
                    },
                    actionId = element.stringOrDefault("actionId"),
                    summary = element.stringOrDefault("summary"),
                )
            }

            "divider" -> UiDividerNode()

            "spacer" -> UiSpacerNode(
                heightDp = element.intOrDefault("heightDp", 8),
            )

            "loading" -> UiLoadingNode(
                text = element.stringOrDefault("text", defaultLoadingText),
            )

            "empty" -> UiEmptyNode(
                title = element.stringOrDefault("title"),
                subtitle = element.stringOrDefault("subtitle"),
            )

            "countdown" -> UiCountdownNode(
                endsAtMs = element.longOrDefault("endsAtMs", 0L),
                durationMs = element.longOrDefault("durationMs", 0L),
                pausedRemainingMs = element.longOrNull("pausedRemainingMs"),
                label = element.stringOrDefault("label"),
                countUp = element.booleanOrDefault("countUp", false),
                showProgress = element.booleanOrDefault("showProgress", true),
                dueActionId = element.stringOrDefault("dueActionId"),
            )

            "debounced_field" -> UiDebouncedFieldNode(
                label = element.stringOrDefault("label"),
                value = element.stringOrDefault("value"),
                actionId = element.stringOrDefault("actionId"),
                hint = element.stringOrDefault("hint"),
                debounceMs = element.intOrDefault("debounceMs", 250),
                submitActionId = element.stringOrDefault("submitActionId"),
                secret = element.booleanOrDefault("secret", false),
                multiline = element.booleanOrDefault("multiline", false),
            )

            "collapsible" -> UiCollapsibleNode(
                title = element.stringOrDefault("title"),
                child = element.decodeChild("child", nextDepth, guard, strict),
                summary = element.stringOrDefault("summary"),
                expandedByDefault = element.booleanOrDefault("expandedByDefault", false),
            )

            "confirm_action" -> UiConfirmActionNode(
                child = element.decodeChild("child", nextDepth, guard, strict),
                actionId = element.stringOrDefault("actionId"),
                title = element.stringOrDefault("title"),
                message = element.stringOrDefault("message"),
                confirmLabel = element.stringOrDefault("confirmLabel"),
                destructive = element.booleanOrDefault("destructive", false),
            )

            "keyed" -> UiKeyedNode(
                key = element.stringOrDefault("key"),
                child = element.decodeChild("child", nextDepth, guard, strict),
            )

            "slider" -> UiSliderNode(
                label = element.stringOrDefault("label"),
                value = element.floatOrDefault("value", 0f),
                min = element.floatOrDefault("min", 0f),
                max = element.floatOrDefault("max", 1f),
                step = element.floatOrDefault("step", 0f),
                actionId = element.stringOrDefault("actionId"),
                unit = element.stringOrDefault("unit"),
                enabled = element.booleanOrDefault("enabled", true),
            )

            else -> {
                if (strict) {
                    throw IllegalArgumentException("Unknown UI node type: ${type ?: "<missing>"}")
                }
                UiSpacerNode(0)
            }
        }
    }

    private fun JsonObject.decodeChild(
        key: String,
        depth: Int,
        guard: TreeGuard,
        strict: Boolean,
    ): UiNode {
        val raw = this[key]
        if (raw !is JsonObject) {
            if (strict) {
                throw IllegalArgumentException("Missing or invalid child object '$key'")
            }
            guard.enter(depth)
            return UiSpacerNode(0)
        }
        return decodeNode(raw, depth, guard, strict)
    }

    private fun JsonObject.decodeChildren(
        key: String,
        depth: Int,
        guard: TreeGuard,
        strict: Boolean,
    ): List<UiNode> {
        val raw = this[key] ?: return emptyList()
        val array = raw as? JsonArray ?: if (strict) {
            throw IllegalArgumentException("Expected array for '$key'")
        } else {
            return emptyList()
        }
        if (array.size > MAX_UI_TREE_NODES) {
            throw IllegalArgumentException("UI tree node count exceeds limit $MAX_UI_TREE_NODES")
        }
        return array.mapNotNull { item ->
            val obj = item as? JsonObject ?: if (strict) {
                throw IllegalArgumentException("Expected JsonObject child in '$key'")
            } else {
                return@mapNotNull null
            }
            decodeNode(obj, depth, guard, strict)
        }
    }

    private fun JsonObject.primitiveOrNull(key: String): JsonPrimitive? {
        val element: JsonElement = this[key] ?: return null
        if (element is JsonNull) return null
        return element as? JsonPrimitive
    }

    private fun JsonObject.stringOrNull(key: String): String? = primitiveOrNull(key)?.contentOrNull

    private fun JsonObject.stringOrDefault(key: String, default: String = ""): String =
        stringOrNull(key) ?: default

    private fun JsonObject.intOrNull(key: String): Int? = primitiveOrNull(key)?.intOrNull

    private fun JsonObject.intOrDefault(key: String, default: Int): Int = intOrNull(key) ?: default

    private fun JsonObject.longOrNull(key: String): Long? = primitiveOrNull(key)?.longOrNull

    private fun JsonObject.longOrDefault(key: String, default: Long): Long = longOrNull(key) ?: default

    private fun JsonObject.floatOrDefault(key: String, default: Float): Float {
        val primitive = primitiveOrNull(key) ?: return default
        val parsed = primitive.floatOrNull ?: primitive.doubleOrNull?.toFloat() ?: return default
        return if (parsed.isFinite()) parsed else default
    }

    private fun JsonObject.booleanOrDefault(key: String, default: Boolean): Boolean =
        primitiveOrNull(key)?.booleanOrNull ?: default

    private fun JsonObject.arrayOrEmpty(key: String, strict: Boolean): JsonArray {
        val raw = this[key] ?: return JsonArray(emptyList())
        return raw as? JsonArray ?: if (strict) {
            throw IllegalArgumentException("Expected array for '$key'")
        } else {
            JsonArray(emptyList())
        }
    }

    private fun <E : Enum<E>> JsonObject.enumOrDefault(
        key: String,
        default: E,
        entries: List<E>,
        strict: Boolean,
    ): E {
        val raw = stringOrNull(key) ?: return default
        return entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
            ?: if (strict) {
                throw IllegalArgumentException("Unknown enum value '$raw' for '$key'")
            } else {
                default
            }
    }

    private fun <E : Enum<E>> JsonObject.nullableEnumOrDefault(
        key: String,
        entries: List<E>,
        strict: Boolean,
    ): E? {
        val raw = stringOrNull(key) ?: return null
        return entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
            ?: if (strict) {
                throw IllegalArgumentException("Unknown enum value '$raw' for '$key'")
            } else {
                null
            }
    }
}
