package com.zzz.auctionhelper

data class Region(val left: Double, val top: Double, val right: Double, val bottom: Double)

data class ScanLayout(
    val board: Region, val valuation: Region, val cost: Region, val clues: Region,
    val price: Region, val finalAuction: Boolean
) {
    val bidStep: Region get() {
        val scale = (board.right - board.left) / 446
        return Region(.5 + 234 * scale, 411.0 / 589, .5 + 338 * scale, 445.0 / 589)
    }

    val leadButton: Region get() {
        val scale = (board.right - board.left) / 446
        return Region(.5 + 357 * scale, 528.0 / 589, .5 + 455 * scale, 561.0 / 589)
    }

    val earlyCost: Region get() {
        val scale = (board.right - board.left) / 446
        return Region(.5 - 175 * scale, 538.0 / 589, .5 - 86 * scale, 569.0 / 589)
    }

    val roundLabel: Region get() {
        val scale = (board.right - board.left) / 446
        return Region(.5 - 134 * scale, 15.0 / 589, .5 - 48 * scale, 53.0 / 589)
    }

    // 只看每张卡右下的绿色大勾，避开左侧的头像确认、品级图标和绿色文字。
    fun acquiredSlots(w: Int, h: Int, pixel: (Int, Int) -> Int): Set<Int> {
        if (finalAuction) return emptySet()
        return (0..2).filterTo(mutableSetOf()) { slot ->
            var count = 0
            val rows = mutableSetOf<Int>()
            val columns = mutableSetOf<Int>()
            for (dy in 0..60 step 3) for (dx in 0..60 step 3) {
                val x = (w / 2 + (399 + dx) * h / 589).coerceAtMost(w - 1)
                val y = (175 + slot * 118 + dy) * h / 589
                val color = pixel(x, y)
                val green = color ushr 8 and 255
                if (green >= 105 && green > (color ushr 16 and 255) + 32 && green > (color and 255) + 36) {
                    count++
                    rows += dy
                    columns += dx
                }
            }
            count >= 55 && rows.size >= 12 && columns.size >= 12
        }
    }

    companion object {
        val wide = forScreen(1280, 589)

        // 中间两块面板随画面高度缩放，两侧留白随屏幕比例变化。
        private fun forScreen(w: Int, h: Int): ScanLayout {
            fun x(px: Int) = .5 + (px - 640.0) * h / (589.0 * w)
            fun box(l: Int, t: Int, r: Int, b: Int) = Region(x(l), t / 589.0, x(r), b / 589.0)
            return ScanLayout(box(260, 128, 706, 501), box(365, 91, 601, 117),
                box(843, 87, 1020, 116), box(850, 128, 1100, 486), box(958, 145, 1049, 174), false)
        }

        fun locate(w: Int, h: Int, pixel: (Int, Int) -> Int): ScanLayout? {
            if (w < 320 || h < 180 || w.toDouble() / h !in 1.60..3.5) return null
            val layout = forScreen(w, h)
            fun light(x: Int, y: Int): Int {
                val p = pixel(w / 2 + (x - 640) * h / 589, y * h / 589)
                return ((p shr 16 and 255) + (p shr 8 and 255) + (p and 255)) / 3
            }
            // 灰色板框和黑色标题条同时存在，过滤结算遮罩、主菜单和黑屏。
            val borders = (150..470 step 10).count { light(255, it) > 71 && light(711, it) > 71 }
            if (borders < 20 || light(332, 101) - light(380, 82) < 45) return null
            // 最终拍卖的三组加价按钮共用一条亮灰色上沿。
            val bar = (760..1080 step 10).count { x -> (397..405).any { light(x,it) > 135 } }
            return layout.copy(finalAuction = bar >= 25)
        }
    }
}
