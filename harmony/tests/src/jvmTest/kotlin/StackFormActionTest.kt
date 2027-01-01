package com.xjtu.toolbox.harmony

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StackFormActionTest {
    @Test fun onlyVisibleChildrenCanHandleActionsAndEditsNeverReplayThem() {
        val id = "851214"
        val ref = "a".repeat(64)
        fun render(command: String = "") = stackForm("StackCard:$id:$command") { child ->
            buildJsonObject { put("child", child) }
        }["child"]?.jsonPrimitive?.content

        render("removeForm")
        try {
            assertEquals("TwoDayCard", render("toggle:$ref"))
            assertEquals("BalanceCard", render("next"))
            assertEquals("BalanceCard:refresh", render("refresh"))
            assertEquals("BalanceCard", render("toggle:$ref"))
            assertEquals("TodoCard", render("next"))
            assertEquals("TodoCard:toggle:$ref", render("toggle:$ref"))
            assertEquals("TodoCard", render("toggle:bad"))
            assertEquals("TodoCard", render("refresh"))
            assertNull(render("edit"))
            assertNull(render("toggle:$ref"))
            assertEquals("TodoCard", render("cancel"))
        } finally {
            render("removeForm")
        }
    }
}
