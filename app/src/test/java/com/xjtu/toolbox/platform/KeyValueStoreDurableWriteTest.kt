package com.xjtu.toolbox.platform

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class KeyValueStoreDurableWriteTest {
    @Test
    fun failedCommitRestoresTheValueVisibleToRetry() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("durable-write-test", Context.MODE_PRIVATE)
        prefs.edit().putString("snapshot", "pending").commit()
        var failNext = true
        val failing = object : SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor {
                val editor = prefs.edit()
                return object : SharedPreferences.Editor by editor {
                    override fun putString(key: String, value: String?): SharedPreferences.Editor {
                        editor.putString(key, value)
                        return this
                    }

                    override fun commit(): Boolean {
                        // 注入 Android 的失败语义：内存先变了，但 commit 返回 false。
                        val result = editor.commit()
                        if (!failNext) return result
                        failNext = false
                        return false
                    }
                }
            }
        }
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = failing
        }
        initAndroidPlatform(context)
        try {
            val store = keyValueStore("durable-write-test")
            assertThrows(IllegalStateException::class.java) { store.putStringDurably("snapshot", "sent") }
            assertEquals("pending", store.getString("snapshot"))
            store.putStringDurably("snapshot", "sent")
            assertEquals("sent", store.getString("snapshot"))
        } finally {
            initAndroidPlatform(app)
        }
    }
}
