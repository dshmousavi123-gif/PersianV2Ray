package ir.persianv2ray.app.vpn

import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class ServerConnectivityTesterTest {
    @Test
    fun measuresTcpHandshakeAgainstLocalListener() {
        ServerSocket(0).use { listener ->
            val accepted = LinkedBlockingQueue<Boolean>()
            val acceptThread = thread(isDaemon = true) {
                listener.accept().use { accepted.offer(true) }
            }

            val elapsedMillis = ServerConnectivityTester.measureTcpConnectMillis(
                host = "127.0.0.1",
                port = listener.localPort
            )

            assertTrue(elapsedMillis >= 0)
            assertTrue(accepted.poll(5, TimeUnit.SECONDS) == true)
            acceptThread.join(TimeUnit.SECONDS.toMillis(5))
        }
    }

    @Test
    fun rejectsInvalidEndpointAndTimeoutBeforeOpeningSocket() {
        assertTrue(runCatching { ServerConnectivityTester.measureTcpConnectMillis("", 443) }.isFailure)
        assertTrue(runCatching { ServerConnectivityTester.measureTcpConnectMillis("example.org", 0) }.isFailure)
        assertTrue(
            runCatching {
                ServerConnectivityTester.measureTcpConnectMillis("example.org", 443, timeoutMillis = 30_001)
            }.isFailure
        )
    }
}
