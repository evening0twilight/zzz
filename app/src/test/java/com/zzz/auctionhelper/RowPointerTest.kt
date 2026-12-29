package com.zzz.auctionhelper

import org.junit.Test
import org.junit.Assert.*

class RowPointerTest {
    @Test fun pointsAtAllThreeRowsOnTheSuppliedScreen() {
        val centers = listOf(.38205, .58455, .786)
        val rows = listOf(225, 344, 463)
        centers.forEachIndexed { i, y ->
            val box = positionPointer(1280, 589, 1280.0/589, .9336, y)!!
            assertEquals(rows[i], box.y + box.height / 2)
            assertTrue(box.x > 1094 && box.x + box.width <= 1280)
        }
    }
    @Test fun fitsBothWideAndSixteenNineScreens() {
        for ((w,h) in listOf(1280 to 720, 2400 to 1080, 2560 to 1440, 1600 to 1200, 2712 to 1220)) {
            val pos = positionPointer(w,h,w.toDouble()/h,.9348,.786)!!
            assertTrue(pos.x + pos.width <= w && pos.y + pos.height <= h)
            assertTrue(pos.x > w/2 + minOf(w,h*16/9)*.4348)
        }
    }
    @Test fun suppressWhenMappingIsUncertain() {
        assertNull(positionPointer(720,1280, .56, .9336,.38))
        assertNull(positionPointer(1280,589, 1.6, .9336,.38))
        assertNull(positionPointer(1280,589, 2.17, Double.NaN,.38))
        assertNull(positionPointer(1280,589, 2.17, .9336,1.2))
    }
}
