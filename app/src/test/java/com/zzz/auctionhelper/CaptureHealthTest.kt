package com.zzz.auctionhelper

import org.junit.Assert.*
import org.junit.Test

class CaptureHealthTest {
    private class TestImage(val release: () -> Unit) : AutoCloseable {
        override fun close() = release()
    }

    @Test fun aCopyFailureStillClosesEachFrameBeforeAcquiringAgain() {
        val health = CaptureHealth()
        var open = 0
        var acquired = 0
        var closed = 0
        var copied = 0
        repeat(20000) { index ->
            try {
                val result = health.read({
                    check(open == 0)
                    if (index % 241 == 0) throw IllegalStateException("acquire")
                    if (index % 41 == 0) null else {
                        acquired++
                        open++
                        TestImage { closed++; open-- }
                    }
                }) {
                    if (index % 331 == 0) throw UnsupportedOperationException("copy")
                    index
                }
                if (result != null) {
                    assertEquals(index, result)
                    copied++
                    health.reset()
                }
            } catch (e: Exception) {
                assertTrue(e.message == "acquire" || e.message == "copy")
                health.failure()
            }
            assertEquals(0, open)
        }
        assertEquals(acquired, closed)
        assertTrue(copied > 19000)
    }

    @Test fun noFramesAndTemporaryGapsAreDifferent() {
        val health = CaptureHealth()
        assertFalse(health.stalled(100))
        assertFalse(health.stalled(2300))
        health.reset()
        assertFalse(health.stalled(2600))
        assertTrue(health.stalled(4900))
        health.failure()
        assertFalse(health.stalled(5100))
    }

    @Test fun retryDelayIsBoundedAndResetsOnFirstGoodFrame() {
        val health = CaptureHealth()
        for (delay in listOf(180L, 420L, 900L, 2000L, 2000L)) {
            health.failure()
            assertEquals(delay, health.retryDelayMs)
        }
        health.reset()
        assertEquals(0, health.failures)
        assertEquals(180L, health.retryDelayMs)
    }
}
