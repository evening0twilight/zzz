package com.zzz.auctionhelper

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer

class PageGuardTest {
    private val guard = PageGuard()
    private val stride = 1280 * 4 + 32
    private val frame = ByteArray(stride * 720)
    private fun start() = guard.start(frame, 1280, 720, stride, 50)
    private fun patch(x: Int, y: Int, w: Int, h: Int, value: Int = 245) {
        for (row in y until y + h) {
            frame.fill(value.toByte(), row * stride + x * 4, row * stride + (x + w) * 4)
        }
    }
    private fun matches(left: Int = 0, right: Int = 1280) =
        guard.matches(ByteBuffer.wrap(frame), 1280, 720, stride, 350, left, right)

    @Test fun timerAndSmallColorFluctuationsDoNotInvalidate() {
        start()
        patch(0, 0, 1280, 720, 10)
        patch(608, 8, 64, 68)
        patch(775, 165, 100, 116)
        assertTrue(matches())
        assertFalse(guard.expired(1749))
        assertTrue(guard.expired(1750))
    }

    @Test fun aChangeInvalidatesTheOriginalEvenIfPageComesBack() {
        start()
        patch(703, 30, 48, 20)
        assertFalse(matches())
        patch(703, 30, 48, 20, 0)
        assertFalse(matches())
        start()
        assertTrue(matches())
    }

    @Test fun spentPriceButtonAndRoundAloneCanInvalidate() {
        for ((x, y) in listOf(1020 to 113, 998 to 268, 1100 to 415, 517 to 30)) {
            frame.fill(0)
            start()
            patch(x, y, 25, 19)
            assertFalse("x=$x, y=$y", matches())
        }
    }

    @Test fun ownDockIsExcludedButStageStillChecked() {
        start()
        patch(1080, 200, 200, 460)
        assertTrue(matches(right = 1070))
        patch(690, 26, 100, 32)
        assertFalse(matches(right = 1070))
    }

    @Test fun paddingAndChangedResolution() {
        start()
        for (i in 0 until 720) frame.fill(100, i * stride + 5120, (i + 1) * stride)
        assertTrue(matches())
        assertFalse(guard.matches(ByteBuffer.wrap(frame), 1280, 710, stride, 360))
        assertFalse(guard.active)
    }
}
