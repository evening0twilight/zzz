package com.zzz.auctionhelper

data class Region(val left: Double, val top: Double, val right: Double, val bottom: Double)

data class ScanLayout(
    val board: Region, val valuation: Region, val cost: Region, val clues: Region,
    val price: Region, val finalAuction: Boolean
) {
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
