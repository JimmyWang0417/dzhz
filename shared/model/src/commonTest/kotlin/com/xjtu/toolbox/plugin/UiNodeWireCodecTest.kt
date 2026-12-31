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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

class UiNodeWireCodecTest {

    @Test
    fun `round-trips all 31 UiNode types losslessly through JSON string`() {
        val tree = UiColumnNode(
            children = listOf(
                UiRowNode(
                    children = listOf(
                        UiWeightNode(
                            weight = 1.5f,
                            child = UiFillWidthNode(
                                UiTextNode(
                                    text = "Hello",
                                    style = UiTextStyle.Title,
                                    secondary = true,
                                    maxLines = 2,
                                    color = UiTextColor.Primary,
                                    argb = 0xFF112233.toInt(),
                                    bold = true,
                                    italic = true,
                                    underline = true,
                                    strikeThrough = true,
                                    actionId = "tap_text",
                                ),
                            ),
                        ),
                        UiTextNode(text = "Plain"),
                    ),
                    spacingDp = 6,
                    horizontal = UiAlign.Center,
                    vertical = UiAlign.End,
                ),
                UiRichTextNode(
                    spans = listOf(
                        UiTextSpan(
                            text = "Link",
                            color = UiTextColor.Success,
                            argb = 0xFF445566.toInt(),
                            bold = true,
                            italic = false,
                            underline = true,
                            strikeThrough = false,
                            actionId = "open_link",
                        ),
                        UiTextSpan(text = " tail"),
                    ),
                    style = UiTextStyle.Section,
                ),
                UiCardNode(
                    child = UiButtonNode(
                        label = "Go",
                        actionId = "go",
                        style = UiButtonStyle.Tonal,
                        enabled = false,
                        fillWidth = true,
                    ),
                    actionId = "card_tap",
                    paddingDp = 12,
                ),
                UiSwitchNode(
                    label = "Notify",
                    checked = true,
                    actionId = "toggle_notify",
                    summary = "Daily summary",
                    enabled = false,
                ),
                UiKeyValueNode(label = "Balance", value = "42.5", secondary = true),
                UiProgressNode(value = 0.75f, label = "Progress"),
                UiGridNode(
                    columns = 2,
                    children = listOf(
                        UiBadgeNode(text = "Hot", tone = UiBadgeTone.Warning),
                        UiListItemNode(
                            title = "Item",
                            subtitle = "Sub",
                            trailing = "Trail",
                            actionId = "open_item",
                        ),
                    ),
                ),
                UiScrollRowNode(
                    children = listOf(
                        UiImageNode(url = "https://example.com/a.png", heightDp = 120),
                        UiIconNode(name = "calendar", sizeDp = 28),
                    ),
                    spacingDp = 10,
                ),
                UiFlowRowNode(
                    children = listOf(
                        UiIconButtonNode(
                            name = "refresh",
                            actionId = "do_refresh",
                            enabled = false,
                            sizeDp = 20,
                            description = "Refresh list",
                        ),
                        UiSelectNode(
                            label = "Campus",
                            value = "xqc",
                            options = listOf(UiOption("xqc", "Xingqing"), UiOption("cxg", "Harbor")),
                            actionId = "pick_campus",
                            summary = "Choose one",
                        ),
                    ),
                    spacingDp = 4,
                ),
                UiFieldNode(label = "Name", value = "Alice", actionId = "edit_name", hint = "Enter name"),
                UiDividerNode(),
                UiSpacerNode(heightDp = 16),
                UiLoadingNode(text = "Working"),
                UiEmptyNode(title = "Nothing", subtitle = "Try later"),
                UiCountdownNode(
                    endsAtMs = 1_700_000_000_000L,
                    durationMs = 60_000L,
                    pausedRemainingMs = 15_000L,
                    label = "Focus",
                    countUp = true,
                    showProgress = false,
                    dueActionId = "timer_due",
                ),
                UiCountdownNode(
                    endsAtMs = 1_700_000_010_000L,
                    durationMs = 30_000L,
                ),
                UiDebouncedFieldNode(
                    label = "Token",
                    value = "abc",
                    actionId = "edit_token",
                    hint = "API token",
                    debounceMs = 400,
                    submitActionId = "submit_token",
                    secret = true,
                    multiline = true,
                ),
                UiCollapsibleNode(
                    title = "Details",
                    child = UiKeyedNode(
                        key = "row-1",
                        child = UiConfirmActionNode(
                            child = UiSliderNode(
                                label = "Volume",
                                value = 0.5f,
                                min = 0f,
                                max = 2f,
                                step = 0.25f,
                                actionId = "set_vol",
                                unit = "x",
                                enabled = false,
                            ),
                            actionId = "confirm_vol",
                            title = "Apply?",
                            message = "Are you sure?",
                            confirmLabel = "Apply",
                            destructive = true,
                        ),
                    ),
                    summary = "Advanced options",
                    expandedByDefault = true,
                ),
            ),
            spacingDp = 14,
            alignment = UiAlign.End,
        )

        val encoded = UiNodeWireCodec.encodeToString(tree)
        val decoded = assertIs<UiColumnNode>(UiNodeWireCodec.decodeFromString(encoded, strict = true))
        assertEquals(14, decoded.spacingDp)
        assertEquals(UiAlign.End, decoded.alignment)
        assertEquals(18, decoded.children.size)

        val row = assertIs<UiRowNode>(decoded.children[0])
        assertEquals(6, row.spacingDp)
        assertEquals(UiAlign.Center, row.horizontal)
        assertEquals(UiAlign.End, row.vertical)
        val weight = assertIs<UiWeightNode>(row.children[0])
        assertEquals(1.5f, weight.weight)
        val fill = assertIs<UiFillWidthNode>(weight.child)
        val text = assertIs<UiTextNode>(fill.child)
        assertEquals("Hello", text.text)
        assertEquals(UiTextStyle.Title, text.style)
        assertEquals(true, text.secondary)
        assertEquals(2, text.maxLines)
        assertEquals(UiTextColor.Primary, text.color)
        assertEquals(0xFF112233.toInt(), text.argb)
        assertEquals(true, text.bold)
        assertEquals(true, text.italic)
        assertEquals(true, text.underline)
        assertEquals(true, text.strikeThrough)
        assertEquals("tap_text", text.actionId)
        val plain = assertIs<UiTextNode>(row.children[1])
        assertNull(plain.color)
        assertNull(plain.argb)

        val rich = assertIs<UiRichTextNode>(decoded.children[1])
        assertEquals(UiTextStyle.Section, rich.style)
        assertEquals(2, rich.spans.size)
        assertEquals("Link", rich.spans[0].text)
        assertEquals(UiTextColor.Success, rich.spans[0].color)
        assertEquals(0xFF445566.toInt(), rich.spans[0].argb)
        assertEquals(true, rich.spans[0].bold)
        assertEquals(false, rich.spans[0].italic)
        assertEquals(true, rich.spans[0].underline)
        assertEquals(false, rich.spans[0].strikeThrough)
        assertEquals("open_link", rich.spans[0].actionId)
        assertNull(rich.spans[1].color)
        assertNull(rich.spans[1].argb)

        val card = assertIs<UiCardNode>(decoded.children[2])
        assertEquals("card_tap", card.actionId)
        assertEquals(12, card.paddingDp)
        val button = assertIs<UiButtonNode>(card.child)
        assertEquals("Go", button.label)
        assertEquals("go", button.actionId)
        assertEquals(UiButtonStyle.Tonal, button.style)
        assertEquals(false, button.enabled)
        assertEquals(true, button.fillWidth)

        val sw = assertIs<UiSwitchNode>(decoded.children[3])
        assertEquals("Notify", sw.label)
        assertEquals(true, sw.checked)
        assertEquals("toggle_notify", sw.actionId)
        assertEquals("Daily summary", sw.summary)
        assertEquals(false, sw.enabled)

        val kv = assertIs<UiKeyValueNode>(decoded.children[4])
        assertEquals("Balance", kv.label)
        assertEquals("42.5", kv.value)
        assertEquals(true, kv.secondary)

        val progress = assertIs<UiProgressNode>(decoded.children[5])
        assertEquals(0.75f, progress.value)
        assertEquals("Progress", progress.label)

        val grid = assertIs<UiGridNode>(decoded.children[6])
        assertEquals(2, grid.columns)
        val badge = assertIs<UiBadgeNode>(grid.children[0])
        assertEquals("Hot", badge.text)
        assertEquals(UiBadgeTone.Warning, badge.tone)
        val listItem = assertIs<UiListItemNode>(grid.children[1])
        assertEquals("Item", listItem.title)
        assertEquals("Sub", listItem.subtitle)
        assertEquals("Trail", listItem.trailing)
        assertEquals("open_item", listItem.actionId)

        val scrollRow = assertIs<UiScrollRowNode>(decoded.children[7])
        assertEquals(10, scrollRow.spacingDp)
        val img = assertIs<UiImageNode>(scrollRow.children[0])
        assertEquals("https://example.com/a.png", img.url)
        assertEquals(120, img.heightDp)
        val icon = assertIs<UiIconNode>(scrollRow.children[1])
        assertEquals("calendar", icon.name)
        assertEquals(28, icon.sizeDp)

        val flowRow = assertIs<UiFlowRowNode>(decoded.children[8])
        assertEquals(4, flowRow.spacingDp)
        val iconBtn = assertIs<UiIconButtonNode>(flowRow.children[0])
        assertEquals("refresh", iconBtn.name)
        assertEquals("do_refresh", iconBtn.actionId)
        assertEquals(false, iconBtn.enabled)
        assertEquals(20, iconBtn.sizeDp)
        assertEquals("Refresh list", iconBtn.description)
        val select = assertIs<UiSelectNode>(flowRow.children[1])
        assertEquals("Campus", select.label)
        assertEquals("xqc", select.value)
        assertEquals("pick_campus", select.actionId)
        assertEquals("Choose one", select.summary)
        assertEquals(listOf("xqc" to "Xingqing", "cxg" to "Harbor"), select.options.map { it.key to it.label })

        val field = assertIs<UiFieldNode>(decoded.children[9])
        assertEquals("Name", field.label)
        assertEquals("Alice", field.value)
        assertEquals("edit_name", field.actionId)
        assertEquals("Enter name", field.hint)

        assertIs<UiDividerNode>(decoded.children[10])
        assertEquals(16, assertIs<UiSpacerNode>(decoded.children[11]).heightDp)
        assertEquals("Working", assertIs<UiLoadingNode>(decoded.children[12]).text)
        val empty = assertIs<UiEmptyNode>(decoded.children[13])
        assertEquals("Nothing", empty.title)
        assertEquals("Try later", empty.subtitle)

        val countdownPaused = assertIs<UiCountdownNode>(decoded.children[14])
        assertEquals(1_700_000_000_000L, countdownPaused.endsAtMs)
        assertEquals(60_000L, countdownPaused.durationMs)
        assertEquals(15_000L, countdownPaused.pausedRemainingMs)
        assertEquals("Focus", countdownPaused.label)
        assertEquals(true, countdownPaused.countUp)
        assertEquals(false, countdownPaused.showProgress)
        assertEquals("timer_due", countdownPaused.dueActionId)

        val countdownRunning = assertIs<UiCountdownNode>(decoded.children[15])
        assertEquals(1_700_000_010_000L, countdownRunning.endsAtMs)
        assertEquals(30_000L, countdownRunning.durationMs)
        assertNull(countdownRunning.pausedRemainingMs)
        assertEquals(false, countdownRunning.countUp)
        assertEquals(true, countdownRunning.showProgress)

        val debounced = assertIs<UiDebouncedFieldNode>(decoded.children[16])
        assertEquals("Token", debounced.label)
        assertEquals("abc", debounced.value)
        assertEquals("edit_token", debounced.actionId)
        assertEquals("API token", debounced.hint)
        assertEquals(400, debounced.debounceMs)
        assertEquals("submit_token", debounced.submitActionId)
        assertEquals(true, debounced.secret)
        assertEquals(true, debounced.multiline)

        val collapsible = assertIs<UiCollapsibleNode>(decoded.children[17])
        assertEquals("Details", collapsible.title)
        assertEquals("Advanced options", collapsible.summary)
        assertEquals(true, collapsible.expandedByDefault)
        val keyed = assertIs<UiKeyedNode>(collapsible.child)
        assertEquals("row-1", keyed.key)
        val confirm = assertIs<UiConfirmActionNode>(keyed.child)
        assertEquals("confirm_vol", confirm.actionId)
        assertEquals("Apply?", confirm.title)
        assertEquals("Are you sure?", confirm.message)
        assertEquals("Apply", confirm.confirmLabel)
        assertEquals(true, confirm.destructive)
        val slider = assertIs<UiSliderNode>(confirm.child)
        assertEquals("Volume", slider.label)
        assertEquals(0.5f, slider.value)
        assertEquals(0f, slider.min)
        assertEquals(2f, slider.max)
        assertEquals(0.25f, slider.step)
        assertEquals("set_vol", slider.actionId)
        assertEquals("x", slider.unit)
        assertEquals(false, slider.enabled)
    }

    @Test
    fun `depth limit allows 24 and rejects 25 on encode and decode`() {
        val depth24 = nestedFillWidth(UiNodeWireCodec.MAX_UI_TREE_DEPTH)
        val encoded24 = UiNodeWireCodec.encode(depth24)
        UiNodeWireCodec.decode(encoded24, strict = true)

        val depth25 = nestedFillWidth(UiNodeWireCodec.MAX_UI_TREE_DEPTH + 1)
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.encode(depth25) }

        val jsonDepth25 = nestedFillWidthJson(UiNodeWireCodec.MAX_UI_TREE_DEPTH + 1)
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.decode(jsonDepth25, strict = false) }
    }

    @Test
    fun `node count limit allows 2000 and rejects 2001 on encode and decode`() {
        val count2000 = UiColumnNode(List(UiNodeWireCodec.MAX_UI_TREE_NODES - 1) { UiSpacerNode(1) })
        val encoded2000 = UiNodeWireCodec.encode(count2000)
        UiNodeWireCodec.decode(encoded2000, strict = true)

        val count2001 = UiColumnNode(List(UiNodeWireCodec.MAX_UI_TREE_NODES) { UiSpacerNode(1) })
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.encode(count2001) }

        val jsonCount2001 = buildJsonObject {
            put("type", "column")
            put(
                "children",
                buildJsonArray {
                    repeat(UiNodeWireCodec.MAX_UI_TREE_NODES) {
                        add(buildJsonObject { put("type", "spacer") })
                    }
                },
            )
        }
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.decode(jsonCount2001, strict = false) }
    }

    @Test
    fun `unknown node type falls back to zero spacer unless strict`() {
        val unknown = buildJsonObject { put("type", "future_widget") }
        val fallback = assertIs<UiSpacerNode>(UiNodeWireCodec.decode(unknown, strict = false))
        assertEquals(0, fallback.heightDp)

        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.decode(unknown, strict = true) }

        val nested = buildJsonObject {
            put("type", "column")
            put("children", buildJsonArray { add(unknown) })
        }
        val decodedColumn = assertIs<UiColumnNode>(UiNodeWireCodec.decode(nested, strict = false))
        assertEquals(0, assertIs<UiSpacerNode>(decodedColumn.children.single()).heightDp)
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.decode(nested, strict = true) }
    }

    @Test
    fun `strict mode rejects non-array and null spans and options unless absent`() {
        val badRichText = buildJsonObject {
            put("type", "rich_text")
            put("spans", "not-an-array")
        }
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.decode(badRichText, strict = true) }
        assertEquals(emptyList(), assertIs<UiRichTextNode>(UiNodeWireCodec.decode(badRichText, strict = false)).spans)

        val objectSpans = buildJsonObject {
            put("type", "rich_text")
            put("spans", buildJsonObject { put("text", "oops") })
        }
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.decode(objectSpans, strict = true) }

        val nullSpans = buildJsonObject {
            put("type", "rich_text")
            put("spans", JsonNull)
        }
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.decode(nullSpans, strict = true) }
        assertEquals(emptyList(), assertIs<UiRichTextNode>(UiNodeWireCodec.decode(nullSpans, strict = false)).spans)

        val absentSpans = buildJsonObject { put("type", "rich_text") }
        assertEquals(emptyList(), assertIs<UiRichTextNode>(UiNodeWireCodec.decode(absentSpans, strict = true)).spans)

        val badSelect = buildJsonObject {
            put("type", "select")
            put("options", 123)
        }
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.decode(badSelect, strict = true) }
        assertEquals(emptyList(), assertIs<UiSelectNode>(UiNodeWireCodec.decode(badSelect, strict = false)).options)

        val objectOptions = buildJsonObject {
            put("type", "select")
            put("options", buildJsonObject { put("key", "a") })
        }
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.decode(objectOptions, strict = true) }

        val nullOptions = buildJsonObject {
            put("type", "select")
            put("options", JsonNull)
        }
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.decode(nullOptions, strict = true) }
        assertEquals(emptyList(), assertIs<UiSelectNode>(UiNodeWireCodec.decode(nullOptions, strict = false)).options)

        val absentOptions = buildJsonObject { put("type", "select") }
        assertEquals(emptyList(), assertIs<UiSelectNode>(UiNodeWireCodec.decode(absentOptions, strict = true)).options)
    }

    @Test
    fun `missing child fallback counts against depth and node limits`() {
        val allowedDepth = nestedFillWidthMissingChild(UiNodeWireCodec.MAX_UI_TREE_DEPTH - 1)
        UiNodeWireCodec.decode(allowedDepth, strict = false)

        val exceededDepth = nestedFillWidthMissingChild(UiNodeWireCodec.MAX_UI_TREE_DEPTH)
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.decode(exceededDepth, strict = false) }

        val halfLimit = UiNodeWireCodec.MAX_UI_TREE_NODES / 2
        val allowedCount = buildJsonObject {
            put("type", "column")
            put(
                "children",
                buildJsonArray {
                    repeat(halfLimit - 1) {
                        add(buildJsonObject { put("type", "fill_width") })
                    }
                    add(buildJsonObject { put("type", "spacer") })
                },
            )
        }
        UiNodeWireCodec.decode(allowedCount, strict = false)

        val exceededCount = buildJsonObject {
            put("type", "column")
            put(
                "children",
                buildJsonArray {
                    repeat(halfLimit) {
                        add(buildJsonObject { put("type", "fill_width") })
                    }
                },
            )
        }
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.decode(exceededCount, strict = false) }
    }

    @Test
    fun `json byte size and nesting depth limits reject oversized payloads before parse`() {
        val prefix = """{"type":"text","text":""""
        val suffix = """"}"""
        val maxAsciiText = "a".repeat(UiNodeWireCodec.MAX_UI_TREE_JSON_BYTES - prefix.length - suffix.length)
        val okJson = prefix + maxAsciiText + suffix
        assertEquals(UiNodeWireCodec.MAX_UI_TREE_JSON_BYTES, okJson.encodeToByteArray().size)
        assertIs<UiTextNode>(UiNodeWireCodec.decodeFromString(okJson, strict = true))

        val tooLargeAscii = prefix + maxAsciiText + "a" + suffix
        assertFailsWith<IllegalArgumentException> {
            UiNodeWireCodec.decodeFromString(tooLargeAscii, strict = false)
        }

        // Multi-byte UTF-8: char length is under limit, but UTF-8 byte length exceeds limit.
        val cjkCount = UiNodeWireCodec.MAX_UI_TREE_JSON_BYTES / 3 + 1
        assertEquals(true, cjkCount + prefix.length + suffix.length < UiNodeWireCodec.MAX_UI_TREE_JSON_BYTES)
        val tooLargeUtf8 = prefix + "中".repeat(cjkCount) + suffix
        assertFailsWith<IllegalArgumentException> {
            UiNodeWireCodec.decodeFromString(tooLargeUtf8, strict = false)
        }

        // Excessively nested unknown object is rejected prior to JSON DOM parsing.
        val deep = "{\"a\":".repeat(UiNodeWireCodec.MAX_UI_JSON_NESTING_DEPTH + 1) + "1" + "}".repeat(UiNodeWireCodec.MAX_UI_JSON_NESTING_DEPTH + 1)
        assertFailsWith<IllegalArgumentException> {
            UiNodeWireCodec.decodeFromString(deep, strict = false)
        }
    }

    @Test
    fun `spans and options limits are enforced on encode and decode`() {
        val maxSpansNode = UiRichTextNode(
            spans = List(UiNodeWireCodec.MAX_UI_RICH_TEXT_SPANS) { UiTextSpan("s$it") },
        )
        val encodedSpans = UiNodeWireCodec.encode(maxSpansNode)
        assertEquals(
            UiNodeWireCodec.MAX_UI_RICH_TEXT_SPANS,
            assertIs<UiRichTextNode>(UiNodeWireCodec.decode(encodedSpans, strict = true)).spans.size,
        )

        val tooManySpansNode = UiRichTextNode(
            spans = List(UiNodeWireCodec.MAX_UI_RICH_TEXT_SPANS + 1) { UiTextSpan("s$it") },
        )
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.encode(tooManySpansNode) }

        val tooManySpansJson = buildJsonObject {
            put("type", "rich_text")
            put(
                "spans",
                buildJsonArray {
                    repeat(UiNodeWireCodec.MAX_UI_RICH_TEXT_SPANS + 1) {
                        add(buildJsonObject { put("text", "x") })
                    }
                },
            )
        }
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.decode(tooManySpansJson, strict = false) }
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.decode(tooManySpansJson, strict = true) }

        val maxOptionsNode = UiSelectNode(
            label = "Pick",
            value = "0",
            options = List(UiNodeWireCodec.MAX_UI_SELECT_OPTIONS) { UiOption("$it", "Option $it") },
            actionId = "pick",
        )
        val encodedOptions = UiNodeWireCodec.encode(maxOptionsNode)
        assertEquals(
            UiNodeWireCodec.MAX_UI_SELECT_OPTIONS,
            assertIs<UiSelectNode>(UiNodeWireCodec.decode(encodedOptions, strict = true)).options.size,
        )

        val tooManyOptionsNode = UiSelectNode(
            label = "Pick",
            value = "0",
            options = List(UiNodeWireCodec.MAX_UI_SELECT_OPTIONS + 1) { UiOption("$it", "Option $it") },
            actionId = "pick",
        )
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.encode(tooManyOptionsNode) }

        val tooManyOptionsJson = buildJsonObject {
            put("type", "select")
            put(
                "options",
                buildJsonArray {
                    repeat(UiNodeWireCodec.MAX_UI_SELECT_OPTIONS + 1) {
                        add(buildJsonObject { put("key", "$it"); put("label", "L$it") })
                    }
                },
            )
        }
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.decode(tooManyOptionsJson, strict = false) }
        assertFailsWith<IllegalArgumentException> { UiNodeWireCodec.decode(tooManyOptionsJson, strict = true) }
    }

    private fun nestedFillWidth(depth: Int): UiNode {
        var current: UiNode = UiSpacerNode(0)
        repeat(depth - 1) {
            current = UiFillWidthNode(current)
        }
        return current
    }

    private fun nestedFillWidthJson(depth: Int) = run {
        var current = buildJsonObject { put("type", "spacer") }
        repeat(depth - 1) {
            val child = current
            current = buildJsonObject {
                put("type", "fill_width")
                put("child", child)
            }
        }
        current
    }

    private fun nestedFillWidthMissingChild(depth: Int) = run {
        var current = buildJsonObject { put("type", "fill_width") }
        repeat(depth - 1) {
            val child = current
            current = buildJsonObject {
                put("type", "fill_width")
                put("child", child)
            }
        }
        current
    }
}
