package com.xjtu.toolbox.error

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashReporterFingerprintTest {

    private fun throwFromA(message: String): Throwable = IllegalArgumentException(message)

    private fun throwFromB(message: String): Throwable = IllegalArgumentException(message)

    private fun missingClassFromA(): Throwable =
        NoClassDefFoundError("x").apply { initCause(ClassNotFoundException("y")) }

    private fun missingClassFromB(): Throwable =
        NoClassDefFoundError("x").apply { initCause(ClassNotFoundException("y")) }

    @Test
    fun sameSiteDifferentMessageSameFingerprint() {
        val a = CrashReporter.fingerprint(throwFromA("""Key "b_6161" was already used"""))
        val b = CrashReporter.fingerprint(throwFromA("""Key "b_7020" was already used"""))
        assertEquals(a, b)
        assertTrue(a, Regex("[0-9a-f]{16}").matches(a))
    }

    @Test
    fun differentSiteDifferentFingerprint() {
        assertNotEquals(
            CrashReporter.fingerprint(throwFromA("same")),
            CrashReporter.fingerprint(throwFromB("same")),
        )
    }

    @Test
    fun differentExceptionTypeDifferentFingerprint() {
        val e1: Throwable = IllegalStateException("same")
        val e2: Throwable = IllegalArgumentException("same")
        assertNotEquals(CrashReporter.fingerprint(e1), CrashReporter.fingerprint(e2))
    }

    @Test
    fun outerFramesCountWhenCauseIsTheSame() {
        assertNotEquals(
            CrashReporter.fingerprint(missingClassFromA()),
            CrashReporter.fingerprint(missingClassFromB()),
        )
    }

    @Test
    fun cyclicCauseTerminates() {
        val a = RuntimeException("a")
        val b = RuntimeException("b", a)
        a.initCause(b)
        assertEquals(16, CrashReporter.fingerprint(a).length)
    }

    @Test
    fun readsFingerprintHeader() {
        val log = "time=2026-12-17 10:00:00\nbuild=6.5.0 (120)\npreview=false\nthread=main\n" +
            "fingerprint=0123456789abcdef\njava.lang.IllegalStateException: x"
        assertEquals("0123456789abcdef", CrashReporter.crashFingerprint(log))
        assertNull(CrashReporter.crashFingerprint("thread=main\njava.lang.IllegalStateException"))
    }
}
