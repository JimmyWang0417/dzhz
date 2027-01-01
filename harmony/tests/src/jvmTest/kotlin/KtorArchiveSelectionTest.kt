import com.xjtu.toolbox.mobile.KtorArchiveSelection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class KtorArchiveSelectionTest {
    @Test fun lateMirrorPlanCannotReplaceTheNewSelection() = runBlocking {
        val resume = CompletableDeferred<Unit>()
        var preview: String? = null
        val first = KtorArchiveSelection(mapOf("file" to "A"))
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            first.preview({ resume.await(); it.getValue("file") }) { preview = it }
        }
        first.close()
        val second = KtorArchiveSelection(mapOf("file" to "B"))
        second.preview({ it.getValue("file") }) { preview = it }
        resume.complete(Unit)
        job.join()
        assertEquals("B", preview)
        assertFalse(first.open)
    }

    @Test fun reopeningIdenticalContentCannotReactivateACancelledPreview() = runBlocking {
        val entries = mapOf("file" to "A")
        val old = KtorArchiveSelection(entries)
        old.close()
        val reopened = KtorArchiveSelection(entries)
        old.preview<String>({ error("cancelled selection") }) { error("stale") }
        reopened.preview({ it.getValue("file") }) { assertEquals("A", it) }
    }
}
