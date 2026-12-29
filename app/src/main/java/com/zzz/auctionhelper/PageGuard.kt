package com.zzz.auctionhelper

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The worker may be inside OCR for many display frames. Compare against its
 * original input, not the preceding sample, so gradual fades also invalidate it.
 * Coordinates match normalize_frame and the PC's 1280 x 720 crops.
 */
internal class PageGuard {
    private class Region(val x: Int, val y: Int, val w: Int, val h: Int, val step: Int, val percent: Int) {
        val samples = IntArray(((w + step - 1) / step) * ((h + step - 1) / step))
    }

    // Omit the animated clock, bidder countdown icons, avatar gutter and row pointer.
    private val regions = buildList {
        add(Region(488, 28, 88, 29, 3, 4))   // round
        add(Region(689, 26, 116, 32, 3, 5))  // stage
        add(Region(335, 111, 239, 29, 4, 5)) // reference
        add(Region(997, 110, 92, 27, 3, 4))  // spent
        add(Region(210, 167, 505, 439, 12, 3))
        for (top in listOf(155, 300, 445)) {
            add(Region(907, top + 12, 265, 39, 5, 8))
            add(Region(974, top + 107, 78, 29, 3, 4))
            add(Region(1066, top + 107, 103, 29, 4, 8))
        }
        add(Region(849, 613, 324, 72, 7, 9))
    }

    private var lastVerified = 0L
    private var width = 0
    private var height = 0
    val active get() = width > 0

    fun clear() { width = 0 }
    fun expired(now: Long) = active && now - lastVerified >= 1400

    fun start(bytes: ByteArray, w: Int, h: Int, stride: Int, now: Long) {
        width = w
        height = h
        sample(ByteBuffer.wrap(bytes), stride, true, 0, w)
        lastVerified = now
    }

    /** left and right exclude any edge covered by our own floating window. */
    fun matches(buffer: ByteBuffer, w: Int, h: Int, stride: Int, now: Long,
                left: Int = 0, right: Int = w): Boolean {
        if (!active || width != w || height != h || !sample(buffer, stride, false, left, right)) {
            clear()
            return false
        }
        lastVerified = now
        return true
    }

    private fun sample(buffer: ByteBuffer, stride: Int, save: Boolean, left: Int, right: Int): Boolean {
        val w = minOf(width, (height * 16.0 / 9).roundToInt())
        val h = minOf(height, (width * 9.0 / 16).roundToInt())
        val x0 = (width - w) / 2
        val y0 = (height - h) / 2
        val offset = buffer.position()
        var observed = 0
        for (r in regions) {
            var index = 0
            var changed = 0
            var seen = 0
            for (y in r.y until r.y + r.h step r.step) {
                val row = offset + (y0 + y * h / 720) * stride
                for (x in r.x until r.x + r.w step r.step) {
                    val px = x0 + x * w / 1280
                    val i = index++
                    if (px < left || px >= right) continue
                    val pos = row + px * 4
                    val red = buffer.get(pos).toInt() and 255
                    val green = buffer.get(pos + 1).toInt() and 255
                    val blue = buffer.get(pos + 2).toInt() and 255
                    if (save) {
                        r.samples[i] = (red shl 16) or (green shl 8) or blue
                    } else {
                        val ref = r.samples[i]
                        if (abs(red - (ref shr 16)) + abs(green - ((ref shr 8) and 255)) +
                            abs(blue - (ref and 255)) > 155) changed++
                    }
                    seen++
                }
            }
            if (seen >= r.samples.size / 2) {
                observed++
                if (changed * 100 >= seen * r.percent) return false
            }
        }
        return observed >= 2
    }
}
