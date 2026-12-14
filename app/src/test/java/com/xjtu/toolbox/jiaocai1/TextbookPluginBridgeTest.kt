package com.xjtu.toolbox.jiaocai1

import com.xjtu.toolbox.account.AccountContext
import java.time.Duration
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TextbookPluginBridgeTest {
    @Test
    fun authorizationRequiresUserAndOnlyReadsOnce() {
        val args = select()
        assertFalse(call("read", agent = true).optBoolean("ok"))
        assertFalse(call("authorize", args, agent = true).optBoolean("ok"))
        assertTrue(call("authorize", args).optBoolean("ok"))
        assertFalse(call("read").optBoolean("ok"))
        val read = call("read", agent = true)
        assertEquals("第七页正文", read.getString("text"))
        assertEquals(7, read.getInt("page"))
        assertFalse(call("read", agent = true).optBoolean("ok"))
    }

    @Test
    fun replacingSelectionRejectsPreviousUiAndClearsGrant() {
        val first = select()
        assertTrue(call("authorize", first).optBoolean("ok"))
        val second = select(index = 1)
        assertFalse(call("read", agent = true).optBoolean("ok"))
        assertFalse(call("authorize", first).optBoolean("ok"))
        assertTrue(call("authorize", second).optBoolean("ok"))
    }

    @Test
    fun grantExpiresAndCannotCrossAccounts() {
        val args = select()
        assertTrue(call("authorize", args).optBoolean("ok"))
        ShadowSystemClock.advanceBy(Duration.ofMinutes(3))
        assertFalse(call("read", agent = true).optBoolean("ok"))

        assertTrue(call("authorize", args).optBoolean("ok"))
        val epoch = AccountContext.switchEpoch
        try {
            AccountContext.advanceSwitchEpoch()
            assertFalse(call("read", agent = true).optBoolean("ok"))
        } finally {
            AccountContext.switchEpoch = epoch
        }
    }

    private fun select(index: Int = 6): String {
        assertTrue(TextbookPluginBridge.select("${LOCAL_PDF_PREFIX}a123456789123456", "测试教材", index))
        val metadata = call("info")
        assertFalse(metadata.has("text"))
        return JSONObject().put("selection", metadata.getString("selection")).toString()
    }

    private fun call(operation: String, args: String = "{}", agent: Boolean = false): JSONObject =
        JSONObject(TextbookPluginBridge.call(
            RuntimeEnvironment.getApplication(),
            "textbook_page_$operation",
            args,
            agent,
            readPage = { _, _, _ -> "第七页正文" },
        ))
}
