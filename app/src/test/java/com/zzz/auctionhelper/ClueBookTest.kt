package com.zzz.auctionhelper

import org.junit.Assert.*
import org.junit.Test

class ClueBookTest {
    private fun frame(round: Int?, spent: Long, selected: Set<Int> = emptySet(), final: Boolean = false) =
        ScanResult(Advice("", "", "", "", null, spent, finalAuction = final), round,
            listOf("所有占格恰好为6格的藏品，其平均单件价值为1,500。", "所有A级藏品的总占格数为?格。"), selected)

    @Test fun purchasedOnlyAndNoDuplicateSpend() {
        val book = ClueBook()
        book.ingest(frame(1, 0))
        assertTrue(book.known.isEmpty())
        repeat(2) { book.ingest(frame(1, 1000, setOf(0, 1))) }
        assertEquals(1, book.known.size)
        book.ingest(frame(2, 1700))
        book.ingest(frame(null, 5400, final = true))
        assertEquals(1, book.known.size)
        assertTrue(book.deductions().single().contains("6格"))
        book.ingest(frame(1, 0))
        assertTrue(book.known.isEmpty())
    }

    @Test fun matchOnlySameScopeAndUnits() {
        val book = ClueBook()
        book.ingest(frame(1, 1000, setOf(0)))
        book.save("S级件数6")
        book.save("6格总占格30")
        assertTrue(book.deductions().none { "≈" in it })
        book.save("6格件数5")
        assertTrue(book.deductions().contains("6格 分项 ≈ 7,500 · 不叠加"))
        book.save("全箱每格均价80601.96")
        book.save("全箱总占格102")
        assertTrue(book.deductions().any { "全箱试算 ≈ 8,221,400" in it })
        book.save("全箱总占格90")
        assertTrue(book.deductions().any { "全箱 数值冲突" in it })
        assertTrue(book.deductions().none { "全箱试算" in it })
    }

    @Test fun correctedOrDeletedCardsStayEdited() {
        val book = ClueBook()
        book.ingest(frame(1, 1000, setOf(0)))
        assertTrue(book.save("全箱总占格100", 0))
        book.ingest(frame(1, 1000, setOf(0)))
        assertEquals(1, book.known.size)
        book.delete(0)
        book.ingest(frame(1, 1000, setOf(0)))
        assertTrue(book.known.isEmpty())
    }

    @Test fun feeCountedOnceAndReset() {
        val book = ClueBook()
        book.ingest(frame(2, 1700))
        book.early = EarlyBid(Initiator.ME, 30000, 1700)
        assertEquals(30000L, book.early.extra(1700))
        book.ingest(frame(null, 31700, final = true))
        assertEquals(0L, book.early.extra(31700))
        assertEquals(0L, EarlyBid(Initiator.OTHER, 30000, null).extra(0))
        book.clear()
        assertEquals(Initiator.NONE, book.early.who)
    }

    @Test fun detectLargeGreenMarkOnly() {
        val found = ScanLayout.wide.acquiredSlots(1280, 589) { x, y ->
            if (x in 1045..1090 && y in 301..345 || x in 1050..1060 && y in 198..208) 0x69ba46 else 0
        }
        assertEquals(setOf(1), found)
    }
}
