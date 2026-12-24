package com.xjtu.toolbox.nav

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SharedMaterialTextTest {
    @Test fun androidAndBridgePreserveRecordsWithoutRepeatingTextOrLinks() {
        val title = "标题\n\n同一条消息\n同一条消息"
        val url = "https://example.org/a"
        val records = listOf(" $title ", " ", title, " $url ", url)
        val expected = "$title\n\n$url"
        assertEquals(expected, SharedMaterialText.normalize(records, listOf(url, "content://image", "file:///private"), "主题"))
        assertEquals(expected, SharedMaterialText.fromRecordsJson(Json.encodeToString(records)))
        assertEquals("主题\n\n$url", SharedMaterialText.normalize(listOf(url), listOf(url), " 主题 "))
        assertEquals("xjtu://agent", SharedMaterialText.fromRecordsJson("""["xjtu://agent"]"""))
    }

    @Test fun capAppliesToTheCombinedTextAfterDeduplicationAndNeverSplitsEmoji() {
        for (length in listOf(8193, 30_000, 30_001)) {
            val text = "文".repeat(length)
            val expected = text.take(30_000)
            assertEquals(expected, SharedMaterialText.normalize(listOf(text)))
            assertEquals(expected, SharedMaterialText.fromRecordsJson(Json.encodeToString(listOf(text))))
        }
        val prefix = "a".repeat(29_997)
        val records = listOf(prefix, prefix, "📚尾")
        assertEquals("$prefix\n\n", SharedMaterialText.normalize(records))
        assertEquals("$prefix\n\n", SharedMaterialText.fromRecordsJson(Json.encodeToString(records)))
    }

    @Test fun malformedOrEmptyBridgePayloadIsNeverTreatedAsALinkOrText() {
        for (payload in listOf("xjtu://agent", "{}", "[1]", "[]", """[" "]""", """["a\u0000b"]""", "a".repeat(262_145))) {
            assertNull(SharedMaterialText.fromRecordsJson(payload))
        }
    }
}
