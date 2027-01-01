package com.xjtu.toolbox.plugin

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import androidx.test.core.app.ApplicationProvider
import com.xjtu.toolbox.testing.ComposeTestApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class)
class AndroidStandaloneHostTest {
    private val context get() = ApplicationProvider.getApplicationContext<ComposeTestApplication>()
    private val call = PluginCapabilityCall("com.example.share", 1, 1L, inUserGesture = true)
    private val all = PluginCapabilityMatrix.ALL_CAPABILITY_IDS
    private val grant = PluginCapabilityGrant(call.pluginId, 1, 1L, all, emptySet(), all, emptySet())

    @Test
    fun unavailableDelegatesAreExcludedFromDiscoveryAndDispatch() = runBlocking {
        val host = PluginV3AndroidBridge.createCapabilityHost(context)
        host.registerPlugin(grant)
        val absent = listOf(
            "cap.cas_site", "cap.file_pick", "cap.dialog_sheet", "cap.home_shortcut", "cap.reminder",
            "core.pkg_file", "cap.screen_ux", "cap.reader_extension", "cap.agent_tool", "cap.offline_ocr",
            "cap.dzpz_read", "cap.iclassface_read", "cap.ebook_shelf", "cap.inbox_read",
        )
        for (id in absent) {
            assertFalse(id, host.hasCapability(call.pluginId, id))
            val result = Json.parseToJsonElement(host.invoke(call, id, "open", "{}")).jsonObject
            assertEquals(id, "capability_unsupported", result.getValue("error").jsonPrimitive.content)
        }
        assertTrue(host.hasCapability(call.pluginId, "cap.campus_map"))
        assertTrue(host.hasCapability(call.pluginId, "cap.campus_weather"))
    }

    @Test
    fun injectedCallbacksEnableOnlyTheCorrespondingCapabilities() = runBlocking {
        var synced: String? = null
        val host = PluginV3AndroidBridge.createCapabilityHost(
            context,
            onReminderSync = { id, _, _, dismiss -> synced = id; dismiss },
            schoolToolBridge = { _, _, _ -> "{}" },
            onScreenUxChanged = {},
            readPackageFile = { _, _ -> byteArrayOf(1) },
        )
        host.registerPlugin(grant)
        for (id in listOf("cap.reminder", "core.pkg_file", "cap.school_tool", "cap.academic_grades", "cap.screen_ux")) {
            assertTrue(id, host.hasCapability(call.pluginId, id))
        }
        assertFalse(host.hasCapability(call.pluginId, "cap.home_shortcut"))
        val result = host.invoke(call, "cap.reminder", "sync", """{"dismiss":true}""")
        assertTrue(Json.parseToJsonElement(result).jsonObject.getValue("synced").jsonPrimitive.boolean)
        assertEquals(call.pluginId, synced)
    }

    @Test
    fun sharesOnlyOwnedBlobsWithReadableUriMimeAndCaption() = runBlocking {
        val host = PluginV3AndroidBridge.createCapabilityHost(context)
        host.registerPlugin(grant)
        val payload = "课程".encodeToByteArray()
        val foreign = host.blobCache.put("com.example.other", payload)
        val denied = host.invoke(call, "cap.share", "share", """{"blobId":"${foreign.blobId}"}""")
        assertEquals("blob_not_found", Json.parseToJsonElement(denied).jsonObject.getValue("error").jsonPrimitive.content)
        assertNull(shadowOf(context).nextStartedActivity)

        val blob = host.blobCache.put(call.pluginId, payload, "text/calendar", "schedule.ics")
        val args = """{"blobId":"${blob.blobId}","title":"Event","text":"Read me"}"""
        val result = host.invoke(call, "cap.share", "share", args)
        assertTrue(Json.parseToJsonElement(result).jsonObject.getValue("shared").jsonPrimitive.boolean)
        val send = nextShareIntent()
        assertEquals("text/calendar", send.type)
        assertEquals("Read me", send.getStringExtra(Intent.EXTRA_TEXT))
        val uri = requireNotNull(IntentCompat.getParcelableExtra(send, Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals("content", uri.scheme)
        assertEquals("${context.packageName}.fileprovider", uri.authority)
        assertEquals(uri, send.clipData?.getItemAt(0)?.uri)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, send.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        assertArrayEquals(payload, context.contentResolver.openInputStream(uri)?.use { it.readBytes() })
    }

    @Test
    fun textOnlyShareStillHasNoAttachment() = runBlocking {
        val host = PluginV3AndroidBridge.createCapabilityHost(context)
        host.registerPlugin(grant)
        host.invoke(call, "cap.share", "share", """{"title":"Event","text":"Read me"}""")
        val send = nextShareIntent()
        assertEquals("text/plain", send.type)
        assertEquals("Read me", send.getStringExtra(Intent.EXTRA_TEXT))
        assertFalse(send.hasExtra(Intent.EXTRA_STREAM))
    }

    private fun nextShareIntent(): Intent {
        val chooser = requireNotNull(shadowOf(context).nextStartedActivity)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = requireNotNull(IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java))
        assertEquals(Intent.ACTION_SEND, send.action)
        return send
    }
}
