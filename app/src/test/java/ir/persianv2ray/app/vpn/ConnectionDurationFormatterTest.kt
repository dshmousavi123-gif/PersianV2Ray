package ir.persianv2ray.app.vpn

import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectionDurationFormatterTest {
    @Test
    fun formatsElapsedHoursMinutesAndSeconds() {
        assertEquals("01:02:02", formatConnectionDuration(startedAtMillis = 1_000, nowMillis = 3_723_000))
    }

    @Test
    fun clampsNegativeElapsedTimeToZero() {
        assertEquals("00:00:00", formatConnectionDuration(startedAtMillis = 5_000, nowMillis = 1_000))
    }
}
