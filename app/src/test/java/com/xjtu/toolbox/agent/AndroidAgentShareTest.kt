package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.AccountContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AndroidAgentShareTest {
    @Test fun textAttachmentDoesNotSplitAnEmojiAtTheLimit() {
        val prefix = "文".repeat(29_999)
        assertEquals(prefix, readSharedTextPrefix((prefix + "📚余下").reader()))
        val exact = prefix.dropLast(1) + "📚"
        assertEquals(exact, readSharedTextPrefix(exact.reader()))
        assertEquals(exact, readSharedTextPrefix((exact + "后续").reader()))
    }

    @Test fun cancelledOnReturnFromIoDeletesWrittenImage() = runBlocking {
        val file = File.createTempFile("share", ".jpg")
        try {
            val task = launch {
                val caller = coroutineContext.job
                AndroidShareOwner().receive { images ->
                    images += file.absolutePath
                    caller.cancel()
                    ImportedAgentShare("", images, false)
                }
            }
            task.join()
            assertTrue(task.isCancelled)
            assertFalse(file.exists())
        } finally {
            file.delete()
        }
    }

    @Test fun sameAccountAfterSwitchCannotReceiveOldImage() = runBlocking {
        val file = File.createTempFile("share", ".jpg")
        val previous = AccountContext.switchEpoch
        try {
            val result = AndroidShareOwner().receive { images ->
                images += file.absolutePath
                AccountContext.advanceSwitchEpoch()
                ImportedAgentShare("", images, false)
            }
            assertNull(result)
            assertFalse(file.exists())
        } finally {
            AccountContext.switchEpoch = previous
            file.delete()
        }
    }
}
