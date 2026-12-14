package com.xjtu.toolbox.jiaocai1

import android.app.Application
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], application = Application::class)
class AndroidLocalPdfStoreTest {

    @Test
    fun evictKeepsImportedPdfAndRemoveDeletesIt() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val pdf = File(app.filesDir, "local_pdfs/abc.pdf").apply { parentFile!!.mkdirs(); writeText("pdf") }
        val page = File(app.cacheDir, "jiaocai1/local_abc/p_0_w1440.jpg").apply { parentFile!!.mkdirs(); writeText("jpg") }
        val store = AndroidLocalPdfStore(app)

        store.evictBook("local:abc")
        assertTrue(pdf.exists())
        assertFalse(page.exists())

        var rowDeleted = false
        assertTrue(store.removeBook("local:abc") { rowDeleted = true })
        assertTrue(rowDeleted)
        assertFalse(pdf.exists())
    }
}
