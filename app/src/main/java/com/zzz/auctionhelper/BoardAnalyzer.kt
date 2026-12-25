package com.zzz.auctionhelper

import kotlin.math.roundToInt

enum class CellRarity(val label: String) {
    C_GREEN("绿C"), B_BLUE("蓝B"), A_PURPLE("紫A"), S_GOLD("金S"), Z_RED("红Z")
}

data class BoardResult(val counts: Map<CellRarity, Int>) {
    val coloredCells get() = counts.values.sum()
    val purpleWarning get() = counts.getOrDefault(CellRarity.A_PURPLE, 0) >= 4
    val summary get() = CellRarity.values().joinToString("  ") { "${it.label} ${counts[it] ?: 0}" }
}

object BoardAnalyzer {
    private const val COLS = 12
    private const val ROWS = 10

    // 归一化棋盘边界，按每格内缩 15% 的矩形周长投票，避开中央图标。
    fun analyze(width: Int, height: Int, region: Region = ScanLayout.wide.board, pixelAt: (Int, Int) -> Int): BoardResult {
        val types = CellRarity.values()
        val counts = types.associateWith { 0 }.toMutableMap()
        val votes = IntArray(types.size)
        fun vote(x: Int, y: Int) {
            val color = classify(pixelAt(x, y)) ?: return
            votes[color.ordinal]++
        }
        fun x(col: Double) = (width * (region.left + col * (region.right - region.left) / COLS)).roundToInt()
        fun y(row: Double) = (height * (region.top + row * (region.bottom - region.top) / ROWS)).roundToInt()

        for (row in 0 until ROWS) {
            val top = y(row + 0.15)
            val bottom = y(row + 0.85)
            for (col in 0 until COLS) {
                val left = x(col + 0.15)
                val right = x(col + 0.85)
                votes.fill(0)
                for (px in left..right) {
                    vote(px, top)
                    vote(px, bottom)
                }
                for (py in top + 1 until bottom) {
                    vote(left, py)
                    vote(right, py)
                }
                val best = votes.indices.maxBy { votes[it] }
                // 过滤暗格上的零星噪点及票数相同的模糊结果。
                val perimeter = 2 * (right - left + bottom - top)
                if (votes[best] >= maxOf(3, perimeter / 10) && votes.count { it == votes[best] } == 1) {
                    val type = types[best]
                    counts[type] = counts.getValue(type) + 1
                }
            }
        }
        return BoardResult(counts)
    }

    private fun classify(pixel: Int): CellRarity? {
        val r = pixel ushr 16 and 255
        val g = pixel ushr 8 and 255
        val b = pixel and 255
        val high = maxOf(r, g, b)
        val delta = high - minOf(r, g, b)
        if (high < 42 || delta < 16 || delta * 5 < high) return null
        val hue = when (high) {
            r -> (360 + 60 * (g - b) / delta) % 360
            g -> 120 + 60 * (b - r) / delta
            else -> 240 + 60 * (r - g) / delta
        }
        return when (hue) {
            in 0..19, in 335..359 -> CellRarity.Z_RED
            in 20..65 -> CellRarity.S_GOLD
            in 76..166 -> CellRarity.C_GREEN
            in 180..249 -> CellRarity.B_BLUE
            in 250..319 -> CellRarity.A_PURPLE
            else -> null
        }
    }
}
