package ir.persianv2ray.app.vpn

import java.net.InetSocketAddress
import java.net.Socket

internal object ServerConnectivityTester {
    fun measureTcpConnectMillis(host: String, port: Int, timeoutMillis: Int = DEFAULT_TIMEOUT_MILLIS): Long {
        val normalizedHost = host.removeSurrounding("[", "]")
        require(
            normalizedHost.isNotBlank() &&
                normalizedHost.length <= MAX_HOST_LENGTH &&
                !normalizedHost.any(Char::isWhitespace) &&
                !normalizedHost.any { it == '[' || it == ']' }
        ) {
            "نشانی سرور معتبر نیست."
        }
        require(port in 1..65535) { "درگاه سرور معتبر نیست." }
        require(timeoutMillis in 1..MAX_TIMEOUT_MILLIS) { "مهلت آزمون معتبر نیست." }

        val startedAt = System.nanoTime()
        Socket().use { socket ->
            socket.connect(InetSocketAddress(normalizedHost, port), timeoutMillis)
        }
        return (System.nanoTime() - startedAt) / NANOS_PER_MILLISECOND
    }

    private const val DEFAULT_TIMEOUT_MILLIS = 5_000
    private const val MAX_TIMEOUT_MILLIS = 30_000
    private const val MAX_HOST_LENGTH = 253
    private const val NANOS_PER_MILLISECOND = 1_000_000L
}
