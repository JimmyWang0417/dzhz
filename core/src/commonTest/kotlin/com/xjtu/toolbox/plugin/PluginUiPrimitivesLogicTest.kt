package com.xjtu.toolbox.plugin

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.xjtu.toolbox.plugin.api.UiBadgeNode
import com.xjtu.toolbox.plugin.api.UiBadgeTone
import com.xjtu.toolbox.plugin.api.UiButtonNode
import com.xjtu.toolbox.plugin.api.UiButtonStyle
import com.xjtu.toolbox.plugin.api.UiCardNode
import com.xjtu.toolbox.plugin.api.UiColumnNode
import com.xjtu.toolbox.plugin.api.UiDebouncedFieldNode
import com.xjtu.toolbox.plugin.api.UiDividerNode
import com.xjtu.toolbox.plugin.api.UiEmptyNode
import com.xjtu.toolbox.plugin.api.UiFieldNode
import com.xjtu.toolbox.plugin.api.UiKeyValueNode
import com.xjtu.toolbox.plugin.api.UiListItemNode
import com.xjtu.toolbox.plugin.api.UiLoadingNode
import com.xjtu.toolbox.plugin.api.UiProgressNode
import com.xjtu.toolbox.plugin.api.UiRowNode
import com.xjtu.toolbox.plugin.api.UiSpacerNode
import com.xjtu.toolbox.plugin.api.UiSwitchNode
import com.xjtu.toolbox.plugin.api.UiTextNode
import com.xjtu.toolbox.plugin.api.UiTextStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PluginUiPrimitivesLogicTest {

    @Test
    fun `computeCountdownMs handles countdown, paused, past zero, and count-up`() {
        assertEquals(
            7_500L to 0.75f,
            computeCountdownMs(
                endsAtMs = 10_000L,
                durationMs = 10_000L,
                pausedRemainingMs = null,
                nowMs = 2_500L,
                countUp = false,
            ),
        )
        assertEquals(
            0L to 0f,
            computeCountdownMs(
                endsAtMs = 10_000L,
                durationMs = 10_000L,
                pausedRemainingMs = null,
                nowMs = 15_000L,
                countUp = false,
            ),
        )
        assertEquals(
            4_000L to 0.4f,
            computeCountdownMs(
                endsAtMs = 10_000L,
                durationMs = 10_000L,
                pausedRemainingMs = 4_000L,
                nowMs = 99_000L,
                countUp = false,
            ),
        )
        assertEquals(
            2_500L to 0.25f,
            computeCountdownMs(
                endsAtMs = 10_000L,
                durationMs = 10_000L,
                pausedRemainingMs = null,
                nowMs = 2_500L,
                countUp = true,
            ),
        )
        assertEquals(
            7_000L to 0.7f,
            computeCountdownMs(
                endsAtMs = 10_000L,
                durationMs = 10_000L,
                pausedRemainingMs = 3_000L,
                nowMs = 99_000L,
                countUp = true,
            ),
        )
        assertEquals(
            10_000L to 1f,
            computeCountdownMs(
                endsAtMs = 10_000L,
                durationMs = 10_000L,
                pausedRemainingMs = null,
                nowMs = 20_000L,
                countUp = true,
            ),
        )
        assertEquals(
            5_000L to 0f,
            computeCountdownMs(
                endsAtMs = 1_000L,
                durationMs = 0L,
                pausedRemainingMs = null,
                nowMs = 6_000L,
                countUp = true,
            ),
        )
    }

    @Test
    fun `formatCountdown formats MM SS and HH MM SS without String format`() {
        assertEquals("00:00", formatCountdown(0L))
        assertEquals("00:00", formatCountdown(-500L))
        assertEquals("00:05", formatCountdown(5_000L))
        assertEquals("01:05", formatCountdown(65_900L))
        assertEquals("59:59", formatCountdown(3_599_000L))
        assertEquals("01:01:01", formatCountdown(3_661_000L))
        assertEquals("12:00:05", formatCountdown((12 * 3600L + 5L) * 1000L))
    }

    @Test
    fun `CountdownDueTracker fires at most once per endsAtMs and dueActionId`() {
        val tracker = CountdownDueTracker()
        assertFalse(tracker.shouldFire(endsAtMs = 1000L, remainingMs = 0L, paused = false, dueActionId = ""))
        assertFalse(tracker.shouldFire(endsAtMs = 1000L, remainingMs = 0L, paused = true, dueActionId = "done"))
        assertFalse(tracker.shouldFire(endsAtMs = 1000L, remainingMs = 500L, paused = false, dueActionId = "done"))

        assertTrue(tracker.shouldFire(endsAtMs = 1000L, remainingMs = 0L, paused = false, dueActionId = "done"))
        assertFalse(tracker.shouldFire(endsAtMs = 1000L, remainingMs = 0L, paused = false, dueActionId = "done"))

        assertTrue(tracker.shouldFire(endsAtMs = 2000L, remainingMs = 0L, paused = false, dueActionId = "done"))
        assertFalse(tracker.shouldFire(endsAtMs = 2000L, remainingMs = 0L, paused = false, dueActionId = "done"))

        // Returning to an earlier deadline with the same action must not re-fire.
        assertFalse(tracker.shouldFire(endsAtMs = 1000L, remainingMs = 0L, paused = false, dueActionId = "done"))
        // Distinct action id at an already-fired deadline should still fire once.
        assertTrue(tracker.shouldFire(endsAtMs = 1000L, remainingMs = 0L, paused = false, dueActionId = "notify"))
        assertFalse(tracker.shouldFire(endsAtMs = 1000L, remainingMs = 0L, paused = false, dueActionId = "notify"))
    }

    @Test
    fun `snapSliderValue clamps and snaps cleanly`() {
        assertEquals(0.37f, snapSliderValue(0.37f, min = 0f, max = 1f, step = 0f))
        assertEquals(0.25f, snapSliderValue(0.37f, min = 0f, max = 1f, step = 0.25f))
        assertEquals(0.5f, snapSliderValue(0.4f, min = 0f, max = 1f, step = 0.25f))
        assertEquals(1f, snapSliderValue(5f, min = 0f, max = 1f, step = 0.25f))
        assertEquals(0f, snapSliderValue(-2f, min = 0f, max = 1f, step = 0.25f))
        assertEquals(0f, snapSliderValue(Float.NaN, min = 0f, max = 10f, step = 1f))
        assertEquals(5f, snapSliderValue(8f, min = 5f, max = 5f, step = 1f))
        assertEquals(9f, snapSliderValue(9.9f, min = 0f, max = 10f, step = 3f))
        assertEquals(3_000_000_000f, snapSliderValue(3_000_000_000f, min = 0f, max = 4_000_000_000f, step = 1f))
        assertEquals(0.5f, snapSliderValue(0.5f, min = 0f, max = 1f, step = 1e-12f))
        assertEquals(Float.MAX_VALUE, snapSliderValue(Float.MAX_VALUE, min = 0f, max = Float.MAX_VALUE, step = 2e38f))
        assertTrue(snapSliderValue(0.5f, min = Float.NaN, max = 1f, step = 0.1f).isFinite())
        assertTrue(snapSliderValue(0.5f, min = 0f, max = Float.POSITIVE_INFINITY, step = 0.1f).isFinite())
        val decoded = assertIs<com.xjtu.toolbox.plugin.api.UiSliderNode>(
            UiNodeWireCodec.decodeFromString("""{"type":"slider","min":"NaN","max":"Infinity","step":"NaN","value":"NaN"}"""),
        )
        assertTrue(decoded.min.isFinite() && decoded.max.isFinite() && decoded.step.isFinite() && decoded.value.isFinite())
    }

    @Test
    fun `shouldSyncSliderExternal syncs immediately when not dragging or disabled`() {
        assertTrue(shouldSyncSliderExternal(dragging = false, enabled = true))
        assertTrue(shouldSyncSliderExternal(dragging = false, enabled = false))
        assertTrue(shouldSyncSliderExternal(dragging = true, enabled = false))
        assertFalse(shouldSyncSliderExternal(dragging = true, enabled = true))
    }

    @Test
    fun `formatSliderValue avoids integer overflow and adapts precision`() {
        assertEquals("42", formatSliderValue(42f, step = 1f))
        assertEquals("42.3", formatSliderValue(42.3f, step = 1f))
        assertEquals("1.5", formatSliderValue(snapSliderValue(1.5f, min = 0.5f, max = 5.5f, step = 1f), step = 1f))
        assertEquals("1.5", formatSliderValue(1.5f, step = 1f))
        assertEquals("-1.5", formatSliderValue(-1.5f, step = 1f))
        assertEquals("1.001", formatSliderValue(snapSliderValue(1.001f, min = 0.001f, max = 5.001f, step = 1f), step = 1f))
        assertEquals("1.001", formatSliderValue(1.001f, step = 1f))
        assertEquals("-1.001", formatSliderValue(-1.001f, step = 1f))
        assertEquals("1.000001", formatSliderValue(1.000001f, step = 1f))
        assertEquals("1.0015", formatSliderValue(1.0015f, step = 1f))
        assertEquals((1e-9f).toString(), formatSliderValue(1e-9f, step = 1f))
        assertEquals((1.0000005f).toString(), formatSliderValue(1.0000005f, step = 1f))
        assertEquals("3000000000", formatSliderValue(3_000_000_000f, step = 1f))
        assertEquals("-3000000000", formatSliderValue(-3_000_000_000f, step = 10f))
        assertEquals((1e25f).toString(), formatSliderValue(1e25f, step = 1e20f))
        assertEquals("0", formatSliderValue(-0.0f, step = 0.1f))
        assertEquals("0.37", formatSliderValue(0.37f, step = 0f))
        assertEquals("0.5", formatSliderValue(0.5f, step = 0.25f))
        assertEquals("-0.05", formatSliderValue(-0.05f, step = 0.01f))
        assertEquals("0.125", formatSliderValue(0.125f, step = 0.001f))
        assertEquals("0.0005", formatSliderValue(0.0005f, step = 0.0001f))
        assertEquals("0.000003", formatSliderValue(0.000003f, step = 0.000001f))
        assertEquals((1e-9f).toString(), formatSliderValue(1e-9f, step = 1e-10f))
        assertEquals("0.0025", formatSliderValue(0.0025f, step = 0f))
        assertEquals("1.5", formatSliderValue(1.5f, step = 1.5f))
        assertEquals("NaN", formatSliderValue(Float.NaN, step = 1f))
    }

    @Test
    fun `shouldAcceptExternalFieldValue protects active IME composition`() {
        val composing = TextFieldValue(
            text = "ni hao",
            selection = TextRange(6),
            composition = TextRange(0, 6),
        )
        assertFalse(shouldAcceptExternalFieldValue(composing, "other"))

        val settled = TextFieldValue(
            text = "hello",
            selection = TextRange(5),
            composition = null,
        )
        assertFalse(shouldAcceptExternalFieldValue(settled, "hello"))
        assertTrue(shouldAcceptExternalFieldValue(settled, "world"))
    }

    @Test
    fun `shouldReconcileFieldValue reverts rejected input when renderRevision advances even with unchanged string`() {
        val initial = FieldDispatchSnapshot(renderRevision = 5, authoritativeValueAtDispatch = "123")
        val edited = TextFieldValue(text = "123a", selection = TextRange(4), composition = null)

        // While waiting for plugin render (same revision and unchanged authoritative string), keep user input.
        assertFalse(shouldReconcileFieldValue(edited, incoming = "123", renderRevision = 5, dispatch = initial))

        // When a rejected render advances renderRevision with the unchanged authoritative string, revert display.
        assertTrue(shouldReconcileFieldValue(edited, incoming = "123", renderRevision = 6, dispatch = initial))

        // When the plugin normalizes the string even without advancing renderRevision, accept immediately.
        assertTrue(shouldReconcileFieldValue(edited, incoming = "123A", renderRevision = 5, dispatch = initial))

        // Active IME composition or pending debounce always blocks rollback.
        val composing = edited.copy(composition = TextRange(0, 4))
        assertFalse(shouldReconcileFieldValue(composing, incoming = "123", renderRevision = 6, dispatch = initial))
        assertFalse(shouldReconcileFieldValue(edited, incoming = "123", renderRevision = 6, dispatch = initial, pendingDebounce = true))

        // No pending dispatch reconciles directly when text differs.
        assertTrue(shouldReconcileFieldValue(edited, incoming = "123", renderRevision = 5, dispatch = null))
        assertFalse(shouldReconcileFieldValue(TextFieldValue("123"), incoming = "123", renderRevision = 6, dispatch = null))
    }

    @Test
    fun `computeGridLayout wraps items and computes row heights across column changes`() {
        val twoCol = computeGridLayout(itemHeights = listOf(40, 60, 30), columns = 2, maxWidth = 210, gapPx = 10)
        assertEquals(210, twoCol.width)
        assertEquals(100, twoCol.cellWidth)
        assertEquals(100, twoCol.height)
        assertEquals(
            listOf(
                GridItemPlacement(x = 0, y = 0, width = 100),
                GridItemPlacement(x = 110, y = 0, width = 100),
                GridItemPlacement(x = 0, y = 70, width = 100),
            ),
            twoCol.placements,
        )

        val threeCol = computeGridLayout(itemHeights = listOf(40, 60, 30), columns = 3, maxWidth = 320, gapPx = 10)
        assertEquals(100, threeCol.cellWidth)
        assertEquals(60, threeCol.height)
        assertEquals(
            listOf(
                GridItemPlacement(x = 0, y = 0, width = 100),
                GridItemPlacement(x = 110, y = 0, width = 100),
                GridItemPlacement(x = 220, y = 0, width = 100),
            ),
            threeCol.placements,
        )
    }

    @Test
    fun `toApiUiNode maps every PluginUiNode variant`() {
        val root = PluginUiNode.Column(
            spacingDp = 10,
            children = listOf(
                PluginUiNode.Row(listOf(PluginUiNode.Text("hi", "title")), spacingDp = 4),
                PluginUiNode.Card("Section", listOf(PluginUiNode.Text("body", "caption"))),
                PluginUiNode.Card("", listOf(PluginUiNode.Divider)),
                PluginUiNode.Button("b1", "Primary", enabled = false, primary = true),
                PluginUiNode.Button("b2", "Secondary", enabled = true, primary = false),
                PluginUiNode.ListItem("li", "Title", "Sub", "End"),
                PluginUiNode.Field("f1", "Single", "v1", "p1", multiline = false),
                PluginUiNode.Field("f2", "Multi", "v2", "p2", multiline = true),
                PluginUiNode.Switch("sw", "Flag", checked = true, enabled = false),
                PluginUiNode.KeyValue("K", "V"),
                PluginUiNode.Progress("P", 0.4f),
                PluginUiNode.Progress("NullP", null),
                PluginUiNode.Badge("B1", "accent"),
                PluginUiNode.Badge("B2", "warning"),
                PluginUiNode.Badge("B3", "other"),
                PluginUiNode.Spacer(12),
                PluginUiNode.Loading("Wait"),
                PluginUiNode.Empty("Empty", "None"),
            ),
        )

        val api = assertIs<UiColumnNode>(root.toApiUiNode())
        assertEquals(10, api.spacingDp)
        assertEquals(18, api.children.size)

        val row = assertIs<UiRowNode>(api.children[0])
        assertEquals(4, row.spacingDp)
        val rowText = assertIs<UiTextNode>(row.children.single())
        assertEquals("hi", rowText.text)
        assertEquals(UiTextStyle.Title, rowText.style)

        val titledCard = assertIs<UiCardNode>(api.children[1])
        val cardCol = assertIs<UiColumnNode>(titledCard.child)
        val cardTitle = assertIs<UiTextNode>(cardCol.children[0])
        assertEquals("Section", cardTitle.text)
        assertEquals(UiTextStyle.Section, cardTitle.style)
        assertTrue(cardTitle.bold)
        val cardBody = assertIs<UiColumnNode>(cardCol.children[1])
        assertEquals(UiTextStyle.Caption, assertIs<UiTextNode>(cardBody.children.single()).style)

        val untitledCard = assertIs<UiCardNode>(api.children[2])
        assertIs<UiDividerNode>(assertIs<UiColumnNode>(untitledCard.child).children.single())

        val b1 = assertIs<UiButtonNode>(api.children[3])
        assertEquals("b1", b1.actionId)
        assertEquals(UiButtonStyle.Filled, b1.style)
        assertFalse(b1.enabled)
        val b2 = assertIs<UiButtonNode>(api.children[4])
        assertEquals(UiButtonStyle.Tonal, b2.style)
        assertTrue(b2.enabled)

        val li = assertIs<UiListItemNode>(api.children[5])
        assertEquals("li", li.actionId)
        assertEquals("Title", li.title)
        assertEquals("Sub", li.subtitle)
        assertEquals("End", li.trailing)

        val f1 = assertIs<UiFieldNode>(api.children[6])
        assertEquals("f1", f1.actionId)
        assertEquals("p1", f1.hint)
        val f2 = assertIs<UiDebouncedFieldNode>(api.children[7])
        assertEquals("f2", f2.actionId)
        assertTrue(f2.multiline)
        assertEquals(0, f2.debounceMs)

        val sw = assertIs<UiSwitchNode>(api.children[8])
        assertEquals("sw", sw.actionId)
        assertTrue(sw.checked)
        assertFalse(sw.enabled)

        val kv = assertIs<UiKeyValueNode>(api.children[9])
        assertEquals("K", kv.label)
        assertEquals("V", kv.value)

        assertEquals(0.4f, assertIs<UiProgressNode>(api.children[10]).value)
        assertEquals(0f, assertIs<UiProgressNode>(api.children[11]).value)

        assertEquals(UiBadgeTone.Accent, assertIs<UiBadgeNode>(api.children[12]).tone)
        assertEquals(UiBadgeTone.Warning, assertIs<UiBadgeNode>(api.children[13]).tone)
        assertEquals(UiBadgeTone.Neutral, assertIs<UiBadgeNode>(api.children[14]).tone)

        assertEquals(12, assertIs<UiSpacerNode>(api.children[15]).heightDp)
        assertEquals("Wait", assertIs<UiLoadingNode>(api.children[16]).text)
        val empty = assertIs<UiEmptyNode>(api.children[17])
        assertEquals("Empty", empty.title)
        assertEquals("None", empty.subtitle)
    }
}
