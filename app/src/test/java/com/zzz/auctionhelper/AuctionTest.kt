package com.zzz.auctionhelper

import org.junit.Assert.*
import org.junit.Test

class AuctionTest {
    private val empty = BoardResult(emptyMap())

    @Test fun hiddenBoardHasNoPrice() {
        val board = BoardAnalyzer.analyze(1280, 589) { x, _ -> if (x % 2 == 0) 0x141414 else 0x888888 }
        assertEquals(0, board.coloredCells)
        val advice = AuctionRules.advise(board, null, null, emptyList())
        assertEquals("等待翻牌或点击识盘", advice.status)
        assertTrue(advice.bid.isEmpty())
        assertFalse(advice.toString().contains("420,000"))
    }

    @Test fun samplesFourInsetEdgesIgnoringIconAndNoise() {
        val colors = listOf(0x3a5540, 0x31436b, 0x562287, 0xe7ba42, 0xd63434)
        val board = BoardAnalyzer.analyze(1280, 589, Region(.2031,.1885,.5797,.8506)) { x, y ->
            val col = ((x - 259.968) / 40.17).toInt()
            val dx = x - (259.968 + col * 40.17)
            val dy = y - 111.03
            when {
                col !in colors.indices || dy !in 0.0..38.9 -> 0
                dx in 12.0..28.0 && dy in 12.0..27.0 -> 0xffffff
                (x + y) % 5 == 0 -> 0xff0000
                dx in 5.0..7.0 || dx in 33.0..35.0 || dy in 5.0..7.0 || dy in 32.0..34.0 -> colors[col]
                else -> 0
            }
        }
        CellRarity.values().forEach { assertEquals(1, board.counts[it]) }
        assertEquals(5, board.coloredCells)
    }

    @Test fun parsesAmounts() {
        val expected = Valuation(123000, 156000)
        assertEquals(expected, AuctionRules.valuation("参考估值：１２３，０００ ～ １５６，０００"))
        assertEquals(expected, AuctionRules.valuation("12.3万—15.6万"))
        assertEquals(expected, AuctionRules.valuation("12.3 至 15.6万"))
        assertEquals(25000L, AuctionRules.cost("本局投入\n25,000"))
        assertEquals(0L, AuctionRules.cost("0"))
    }

    @Test fun rejectsAmbiguousAmounts() {
        listOf("", "0-0", "8000", "500-200", "300-400-500", "12?-18万").forEach {
            assertNull(AuctionRules.valuation(it))
        }
        listOf("本局投入", "3,00", "0.5", "-100", "1?00").forEach { assertNull(AuctionRules.cost(it)) }
        val advice = AuctionRules.advise(empty, Valuation(50000, 60000), null, emptyList())
        assertFalse(advice.bid.contains("建议最高"))
    }

    @Test fun pricesOnlyFromOfficialRangeAndCost() {
        val range = Valuation(123000, 156000)
        val advice = AuctionRules.advise(empty, range, 23000, emptyList())
        assertTrue(advice.bid.contains("参考保本线: 100,000"))
        assertTrue(advice.bid.contains("建议最高出价: 90,000"))
        assertTrue(AuctionRules.advise(empty, range, 124000, emptyList()).bid.contains("0（停手）"))
    }

    @Test fun purpleThresholdAndCluePriority() {
        fun status(n: Int) = AuctionRules.advise(BoardResult(mapOf(CellRarity.A_PURPLE to n)), null, 0, emptyList()).status
        assertFalse(status(3).contains("紫货偏多"))
        assertTrue(status(4).contains("紫货偏多"))
        listOf("单格均价", "均价", "平均单件价值", "S级总价值", "完整信息").forEach {
            assertEquals("【T0优先】", AuctionRules.grade(it))
        }
        listOf("品质和轮廓", "全部藏品的品质", "Ａ 级", "S级", "Z级").forEach {
            assertEquals("【T1推荐】", AuctionRules.grade(it))
        }
        listOf("轮廓", "品类").forEach { assertEquals("【T2跳过】", AuctionRules.grade(it)) }
        val clues = AuctionRules.advise(empty, null, null, listOf("单 格均价", "品质和轮廓", "品类")).clues
        assertTrue(clues.contains("提前竞拍打信息差"))
        assertTrue(clues.contains("3 【T2跳过】"))
    }

    @Test fun roundFourExampleAndEntryFee() {
        val range = Valuation(113900, 1597250)
        val estimate = AuctionRules.bidText(range, 5400, 0, 80000)
        assertTrue(estimate.contains("97,650"))
        assertEquals(20000L, AuctionRules.parseStep("+20,000"))
        assertNull(AuctionRules.parseStep("-20,000"))
        val next = AuctionRules.bidText(range, 5400, 0, 80000, step = 20000, leading = true)
        assertTrue(next.contains("下一口 100,000 · 超限停手"))
        assertTrue(next.contains("已领先"))
        assertTrue(estimate.contains("108,500"))
        assertTrue(AuctionRules.bidText(range, 5400, 50000, 80000).contains("超限停手"))
        assertTrue(AuctionRules.bidText(range, 5400, 100000).contains("7,650"))
        assertTrue(AuctionRules.bidText(range, 5400, 0, 100000, true).contains("超限停手"))
    }

    @Test fun averageRequiresMatchingCount() {
        assertEquals(8221400L, AuctionRules.averageTotal("80,601.96", "102"))
        assertNull(AuctionRules.averageTotal("200", "121"))
        assertNull(AuctionRules.averageTotal("200", ""))
        assertTrue(AuctionRules.clueTip("所有占格恰好为2格的藏品，其平均单件价值为?").contains("同组件数"))
    }

    @Test fun rejectBlackFrames() {
        assertNull(ScanLayout.locate(1280, 589) { _, _ -> 0 })
        assertNull(ScanLayout.locate(1920, 1080) { _, _ -> 0x888888 })
    }
}
