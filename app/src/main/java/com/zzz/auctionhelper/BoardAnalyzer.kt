package com.zzz.auctionhelper

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class CellRarity {
    EMPTY, UNKNOWN_ICON, C_GREEN, B_BLUE, A_PURPLE, S_GOLD, Z_RED
}

data class AnalysisResult(
    val counts: Map<CellRarity, Int>,
    val estimatedEv: Int,
    val safeMaxBid: Int,
    val rebateBreakeven: Int,
    val summaryText: String
)

object BoardAnalyzer {
    // 根据用户实机截图 (1280x589) 精确标定的 12x10 棋盘归一化坐标
    const val BOARD_LEFT = 0.2031f
    const val BOARD_RIGHT = 0.5797f
    const val BOARD_TOP = 0.1885f
    const val BOARD_BOTTOM = 0.8506f

    const val COLS = 12
    const val ROWS = 10

    // 单格参考期望价值（可根据社区最新图鉴微调）
    private val VALUE_PER_CELL = mapOf(
        CellRarity.C_GREEN to 2200,
        CellRarity.B_BLUE to 8500,
        CellRarity.A_PURPLE to 28000,
        CellRarity.S_GOLD to 110000,
        CellRarity.Z_RED to 320000,
        CellRarity.UNKNOWN_ICON to 9500,
        CellRarity.EMPTY to 3500 // 未翻开格子的保守均值期望
    )

    fun analyze(bitmap: Bitmap): AnalysisResult {
        val w = bitmap.width
        val h = bitmap.height

        val leftPx = (w * BOARD_LEFT).toInt()
        val rightPx = (w * BOARD_RIGHT).toInt()
        val topPx = (h * BOARD_TOP).toInt()
        val bottomPx = (h * BOARD_BOTTOM).toInt()

        val cellW = (rightPx - leftPx).toFloat() / COLS
        val cellH = (bottomPx - topPx).toFloat() / ROWS

        val counts = mutableMapOf<CellRarity, Int>()
        CellRarity.values().forEach { counts[it] = 0 }

        for (r in 0 until ROWS) {
            for (c in 0 until COLS) {
                val cx = (leftPx + (c + 0.5f) * cellW).toInt().coerceIn(0, w - 1)
                val cy = (topPx + (r + 0.5f) * cellH).toInt().coerceIn(0, h - 1)
                val rarity = classifyCell(bitmap, cx, cy)
                counts[rarity] = (counts[rarity] ?: 0) + 1
            }
        }

        // 计算整盘数学期望 EV
        var ev = 0.0
        for ((rarity, count) in counts) {
            val unitVal = VALUE_PER_CELL[rarity] ?: 0
            ev += count * unitVal
        }

        val evInt = ev.roundToInt()
        // 建议稳赚最高出价（留 15% 安全边际）
        val safeMax = (evInt * 0.85).roundToInt()
        // 25% 超价返还机制下的极限止损线（对手抬价时）
        val rebateLine = (evInt * 0.95).roundToInt()

        val cCnt = counts[CellRarity.C_GREEN] ?: 0
        val bCnt = counts[CellRarity.B_BLUE] ?: 0
        val aCnt = counts[CellRarity.A_PURPLE] ?: 0
        val sCnt = counts[CellRarity.S_GOLD] ?: 0
        val zCnt = counts[CellRarity.Z_RED] ?: 0
        val uCnt = counts[CellRarity.UNKNOWN_ICON] ?: 0

        val summary = "绿C:${cCnt} 蓝B:${bCnt} 紫A:${aCnt} 金S:${sCnt} 红Z:${zCnt} 灰:${uCnt}"
        return AnalysisResult(counts, evInt, safeMax, rebateLine, summary)
    }

    private fun classifyCell(bitmap: Bitmap, cx: Int, cy: Int): CellRarity {
        // 采样中心 5x5 区域求平均 RGB，抗锯齿和图标干扰
        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var n = 0

        val xStart = max(0, cx - 2)
        val xEnd = min(bitmap.width - 1, cx + 2)
        val yStart = max(0, cy - 2)
        val yEnd = min(bitmap.height - 1, cy + 2)

        for (y in yStart..yEnd) {
            for (x in xStart..xEnd) {
                val p = bitmap.getPixel(x, y)
                rSum += Color.red(p)
                gSum += Color.green(p)
                bSum += Color.blue(p)
                n++
            }
        }

        if (n == 0) return CellRarity.EMPTY
        val r = (rSum / n).toInt()
        val g = (gSum / n).toInt()
        val b = (bSum / n).toInt()
        val maxC = max(r, max(g, b))

        // 1. 空暗格（实测均值约 [20, 20, 20]）
        if (maxC < 42) return CellRarity.EMPTY

        // 2. 紫 A（实测约 [86, 34, 135]）
        if (b > g + 30 && r > g + 20) return CellRarity.A_PURPLE

        // 3. 红 Z（高红低绿蓝）
        if (r > 115 && r > g + 45 && r > b + 45) return CellRarity.Z_RED

        // 4. 金 S（高红高绿低蓝）
        if (r > 125 && g > 95 && r > b + 45 && g > b + 30) return CellRarity.S_GOLD

        // 5. 绿 C（实测约 [58, 85, 64]）
        if (g > r + 12 && g > b + 8) return CellRarity.C_GREEN

        // 6. 蓝 B（实测约 [49, 67, 107] / [35, 42, 64]）
        if (b > r + 15 && b > g + 10) return CellRarity.B_BLUE

        // 7. 灰色品类图标（已显示品类但未显示稀有度）
        if (maxC >= 55) return CellRarity.UNKNOWN_ICON

        return CellRarity.EMPTY
    }
}
