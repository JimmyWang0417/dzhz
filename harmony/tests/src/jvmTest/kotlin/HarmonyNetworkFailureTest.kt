import com.xjtu.toolbox.platform.NetworkFailure
import com.xjtu.toolbox.platform.classifyCurlNetworkFailure
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private class FakeTimeoutException(message: String? = null, cause: Throwable? = null) : RuntimeException(message, cause)
private class FakeUnknownHostException(message: String? = null) : RuntimeException(message)
private class FakeConnectException(message: String? = null) : RuntimeException(message)
private class FakeSslHandshakeException(message: String? = null) : RuntimeException(message)
private class FakeCurlHttpRequestException(message: String? = null, cause: Throwable? = null) : RuntimeException(message, cause)

class HarmonyNetworkFailureTest {
    @Test
    fun classifiesAllFiveNetworkFailureKinds() {
        assertEquals(NetworkFailure.NO_HOST, classifyCurlNetworkFailure(RuntimeException("Could not resolve host: example.invalid")))
        assertEquals(NetworkFailure.NO_HOST, classifyCurlNetworkFailure(RuntimeException("curl error 6: name lookup")))
        assertEquals(NetworkFailure.NO_HOST, classifyCurlNetworkFailure(FakeUnknownHostException("no dns")))

        assertEquals(NetworkFailure.TIMEOUT, classifyCurlNetworkFailure(FakeTimeoutException("deadline")))
        assertEquals(NetworkFailure.TIMEOUT, classifyCurlNetworkFailure(RuntimeException("Operation timed out after 15000ms")))
        assertEquals(NetworkFailure.TIMEOUT, classifyCurlNetworkFailure(RuntimeException("CURLE_OPERATION_TIMEDOUT (28)")))

        assertEquals(NetworkFailure.REFUSED, classifyCurlNetworkFailure(FakeConnectException("refused")))
        assertEquals(NetworkFailure.REFUSED, classifyCurlNetworkFailure(RuntimeException("Failed to connect: Connection refused")))
        assertEquals(NetworkFailure.REFUSED, classifyCurlNetworkFailure(RuntimeException("curl error 7")))

        assertEquals(NetworkFailure.TLS, classifyCurlNetworkFailure(FakeSslHandshakeException("bad cert")))
        assertEquals(NetworkFailure.TLS, classifyCurlNetworkFailure(RuntimeException("SSL peer certificate was not OK")))
        assertEquals(NetworkFailure.TLS, classifyCurlNetworkFailure(RuntimeException("curl code 60")))

        assertEquals(NetworkFailure.IO, classifyCurlNetworkFailure(IOException("stream broken")))
        assertEquals(NetworkFailure.IO, classifyCurlNetworkFailure(FakeCurlHttpRequestException("Recv failure: Connection reset by peer")))
        assertEquals(NetworkFailure.IO, classifyCurlNetworkFailure(RuntimeException("curl error 52: empty reply")))
    }

    @Test
    fun walksCauseChainAndIgnoresNonNetworkErrors() {
        val wrapped = RuntimeException("outer", IllegalStateException("middle", FakeTimeoutException("inner timeout")))
        assertEquals(NetworkFailure.TIMEOUT, classifyCurlNetworkFailure(wrapped))
        assertNull(classifyCurlNetworkFailure(IllegalArgumentException("bad input")))
        assertNull(classifyCurlNetworkFailure(RuntimeException("JSON parsing failed")))
    }
}
