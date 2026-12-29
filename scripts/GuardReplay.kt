package com.zzz.auctionhelper

import java.io.File
import java.nio.ByteBuffer
import javax.imageio.ImageIO

// Host JVM only. Compile with PageGuard.kt and pass four distinct JPG files:
// purchase, auction, reveal and round two. No screenshot is embedded in the APK.
fun main(args: Array<String>) {
    require(args.size == 4) { "Expected four auction screenshots" }
    for (w in listOf(1280,2400)) {
        val stride = 4 * w + 64
        val h = (w * 589.0 / 1280 + 0.5).toInt()
        val pages = args.map {
            val im = ImageIO.read(File(it))
            val data = ByteBuffer.allocateDirect(stride*h)
            for (y in 0 until h) {
                data.position(y*stride)
                for (x in 0 until w) data.putInt(im.getRGB(x*im.width/w, y*im.height/h) shl 8)
            }
            data.rewind()
            data
        }
        val guard = PageGuard()
        var changed = 0
        var same = 0
        for ((index, from) in pages.withIndex()) {
            val input = ByteArray(stride*h)
            from.duplicate().get(input)
            for ((j, to) in pages.withIndex()) {
                for ((left,right) in listOf(0 to w,w/5 to w,0 to (4*w/5))) {
                    guard.start(input,w,h,stride,0)
                    repeat(10) { check(guard.matches(from,w,h,stride,it*150L,left,right)); same++ }
                    check(guard.matches(to,w,h,stride,1500,left,right) == (index == j)) { "incorrect decision width=$w index=$index to=$j $left $right" }
                    if (index!=j) {
                        changed++
                        check(!guard.active)
                    }
                }
            }
        }
        println("width=$w: rejected $changed transitions, kept $same stable samples")
    }
}
