"""On-host smoke tests against the same package and data layout as the APK."""
import json
from tempfile import TemporaryDirectory
import time
import unittest
from PIL import Image

from mobile_advisor import Advisor, ScanSettings, normalize_frame, scan_period


class FakeOcr:
    def recognize(self, rgba, width, height):
        assert len(rgba) == width * height * 4
        lines = []
        if (width, height) == (1040, 125):
            for x, label in [(425, "第1回合"), (650, "线索购买")]:
                lines.append([[[x, 5], [x+80, 5], [x+80, 26], [x, 26]], label, 0.99])
        return json.dumps(lines)


class MobileTests(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.advisor = Advisor(folder.name, FakeOcr())
        self.addCleanup(self.advisor.close)

    def test_mobile_center_and_padded_stride(self):
        image = Image.new("RGBA", (1604, 720), "black")
        image.putpixel((160, 0), (199, 47, 86, 255))
        table = normalize_frame(image.tobytes(), 1600, 720, 1604 * 4)
        self.assertEqual(table.size, (1280, 720))
        self.assertEqual(table.getpixel((0, 0)), (199, 47, 86))

    def test_wait_for_incomplete_clues(self):
        self.assertEqual(len(self.advisor.engine.all_items), 355)
        value = json.loads(self.advisor.scan(bytes(1600*720*4), 1600, 720, 6400,
                                            '{"strategy":"1207","risk_mode":"neutral"}'))
        self.assertEqual(value["stage"], "buy")
        self.assertFalse(value["hints"])
        self.assertTrue(self.advisor.session.active)
        self.advisor.reset()
        self.assertFalse(self.advisor.session.active)

    def test_final_bid_uses_upstream_cap_and_hint(self):
        state = dict(stage="final_bid", bids=[1750000], timer=4, spent=0, round_num=4,
                     board=dict(items=[], unknown_cells=120, revealed_cells=0),
                     my_bid=0, est_low=3000000, est_high=4000000, final_can_raise=True)
        advice = self.advisor.engine.advise(state.copy(), [], agent_mode="miyabi", max_round=4, tier="mid", risk_mode="conservative")
        result = self.advisor.process(Image.new("RGB", (1280,720)), state, time.monotonic(), ScanSettings())
        self.assertEqual(result["limit"], advice["ev"]["max_bid"])
        self.assertEqual(result["total"], advice["ev"]["ev_total"])
        self.assertEqual(result["head"], advice["headline"])
        self.assertLess(scan_period("final_bid", 4), scan_period("final_bid", 10))

    def test_exact_assets_and_probability_engine(self):
        self.advisor.engine.set_strategy("exact_calc")
        state = dict(stage="buy", round_num=3,
                     board=dict(items=[], unknown_cells=120, revealed_cells=0, dark_cells=[]))
        ev = self.advisor.engine.evaluate_board(state, ["所有藏品占格每格的均价为50,000"], tier="vip")
        self.assertGreater(ev["ev_total"], 0)
        self.assertEqual(ev["strategy_id"], "exact_calc")

    def test_display_never_suggests_a_fabricated_win_rate(self):
        from mobile_advisor import display_metrics
        ev = dict(strategy_id="1207", tier="mid", max_bid=250000, ev_total=310000, box_std=15000)
        self.assertAlmostEqual(display_metrics({}, ev, [], 10000)["rate"], .5)
        self.assertIsNone(display_metrics({"est_high": 240000}, ev, [], 0)["rate"])
        ev["strategy_id"] = "exact_calc"
        self.assertIsNone(display_metrics({}, ev, [], 0)["rate"])
        ev["dark_components"] = {"mobile_break_even": .63}
        self.assertEqual(display_metrics({}, ev, [], 0)["rate"], .63)

    def test_purchase_and_reference_mismatch(self):
        from mobile_advisor import display_metrics
        from types import SimpleNamespace
        state = dict(stage="buy", clues=[dict(text="最高品质", price=1000)] * 3,
                     est_low=39000, est_high=430650)
        hints = [SimpleNamespace(key="buy_slot_1", secondary=False)]
        info = display_metrics(state, {"max_bid": 1500000}, hints, 0)
        self.assertEqual((info["slot"], info["price"], info["offer"]), (1, 1000, "最高品质"))
        self.assertIn("勿跟价", info["warning"])
        self.assertIsNone(info["rate"])
        self.assertEqual(display_metrics(state, {}, [], 0)["slot"], 0)

    def test_pointer_uses_only_primary_pc_action(self):
        from mobile_advisor import row_target
        from auction_advisor.action_hints import resolve_action_hints, ACTION_RECTS
        for n in range(1, 4):
            for stage, label, key in (("buy", f"建议买第 {n} 条", f"buy_slot_{n}"),
                                      ("clue_bid", f"选 选项 {n} -> 上限 12,000", f"bid_slot_{n}")):
                hints = resolve_action_hints(stage, {}, {"headline": label})
                self.assertEqual(row_target(stage, hints), dict(slot=n, rect=ACTION_RECTS[key]))
                self.assertIsNone(row_target(stage, hints[1:]))
                self.assertIsNone(row_target("final_bid", hints))
        for label in ("等待线索", "继续", "同步线索"):
            hints = resolve_action_hints("buy", {}, {"headline": label})
            self.assertIsNone(row_target("buy", hints))
