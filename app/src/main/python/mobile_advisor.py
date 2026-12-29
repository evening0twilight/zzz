"""Android adapters. All auction decisions are made by the pinned FramePipeline."""
import json
import math
import os
from pathlib import Path
import sys
import time

from PIL import Image
from mobile_ocr import AndroidOcr
import assets  # Ensure Chaquopy has extracted the data package before the engine loads.
if "java" in sys.modules or hasattr(sys, "getandroidapilevel") or os.environ.get("ADVISOR_HIGHS_LIB"):
    import android_highs
    sys.modules["highspy"] = android_highs

from auction_advisor.agents import AGENT_NAMES
from auction_advisor.catalog import load_catalog
from auction_advisor.events import ScanSettings
from auction_advisor.pipeline import FramePipeline
from auction_advisor.resources import load_templates
from auction_advisor.settings import SCAN_TIMING, FINAL_BID_SNIPE_SECONDS
from auction_advisor.settlement_board import SettlementBoardReader
from auction_advisor.storage import MatchStore
from auction_advisor.tier_rules import get_tier_rule, infer_tier_from_state
from auction_advisor.strategies import load_strategies
from auction_advisor.valuation import ValuationEngine
from auction_advisor.vision.merge import MatchSession
from auction_advisor.vision.parse import VisionAnalyzer

ASSETS = Path(assets.__file__).resolve().parent


def normalize_frame(rgba, width, height, stride):
    # The mobile auction table is centered and scaled by height on wide phones.
    image = Image.frombytes("RGB", (width, height), bytes(rgba), "raw", "RGBX", stride, 1)
    w = min(width, round(height * 16 / 9))
    h = min(height, round(width * 9 / 16))
    x, y = (width - w) // 2, (height - h) // 2
    return image.crop((x, y, x + w, y + h))


def scan_period(stage, timer):
    if stage in ("idle", "lobby", "other"):
        return SCAN_TIMING["idle_period"]
    if stage == "final_bid" and timer and 0 < timer <= FINAL_BID_SNIPE_SECONDS:
        return SCAN_TIMING["final_window_period"]
    return SCAN_TIMING["active_period" if stage in ("buy", "public", "clue_log", "rush",
                                                  "matching", "match_found", "stage_popup") else "bid_period"]


def row_target(stage, hints):
    """Only a confirmed PC action may identify a row. A price is secondary."""
    prefix = {"buy": "buy_slot_", "clue_bid": "bid_slot_"}.get(stage)
    if prefix:
        for hint in hints:
            if not hint.secondary and hint.key in (prefix+"1", prefix+"2", prefix+"3"):
                return dict(slot=int(hint.key[-1]), rect=hint.rect)
    return None


def display_metrics(state, ev, hints, spent):
    """Read the completed decision. No UI values feed back into the solver."""
    cap = ev.get("max_bid") or 0
    high, low = state.get("est_high"), state.get("est_low")
    offers = state.get("clues") or [] if state.get("stage") == "buy" else []
    warning = ""
    if high and cap > high:
        warning = "上限超出参考价，勿跟价"
    elif offers and not infer_tier_from_state(state):
        warning = "场次待核，勿按默认上限跟价"
    selected = next((int(h.key[-1]) for h in hints
                     if not h.secondary and h.key.startswith("buy_slot_")), 0)
    offer = offers[selected - 1] if 0 < selected <= len(offers) else {}
    dark = ev.get("dark_components") or {}
    rate, method = None, ""
    if cap and not warning:
        if ev.get("strategy_id") == "exact_calc":
            rate = dark.get("mobile_break_even")
            method = "组合样本加权" if rate is not None else "有效样本不足"
        elif (ev.get("box_std") or 0) > 0:
            threshold = cap + get_tier_rule(ev["tier"]).entry_fee + spent
            rate = 0.5 * math.erfc((threshold - ev["ev_total"]) / (math.sqrt(2) * ev["box_std"]))
            method = "正态近似"
    return dict(estLow=low, estHigh=high, warning=warning, slot=selected,
                offer=offer.get("text") or "", price=offer.get("price"),
                rate=rate, method=method, source=dark.get("reliability_source") or "",
                modelTier=ev.get("tier_name") or "")


class Advisor:
    def __init__(self, directory, bridge):
        self.ocr = AndroidOcr(bridge)
        self.store = MatchStore(Path(directory))
        items = load_catalog(ASSETS / "catalog/items.csv")
        self.vision = VisionAnalyzer(load_templates(ASSETS / "templates", items))
        profiles = load_strategies(ASSETS / "strategies")
        if not all(profiles.get(key) and profiles[key].source_path for key in ("1207", "exact_calc")):
            raise RuntimeError("策略数据不完整")
        self.engine = ValuationEngine(items, self.store.iter_history, strategies=profiles)
        self._start()

    def _start(self):
        self.session = MatchSession(self.store, lambda rec: self.engine.reload_cell_ev(rec["tier"]),
                                    SettlementBoardReader(self.vision.templates).read)
        self.pipeline = FramePipeline(self.session, self.engine)

    def reset(self):
        self.close()
        self._start()

    def close(self):
        self.session.finish_settlement()

    def scan(self, pixels, width, height, stride, config):
        started = time.monotonic()
        image = normalize_frame(pixels, width, height, stride)
        options = json.loads(config)
        strategy = options.pop("strategy")
        if strategy != self.engine.strategy_id:
            self.engine.set_strategy(strategy)
        self.session.poll_settlement()
        state = self.vision.parse_screen(image, self.ocr)
        result = self.process(image, state, started, ScanSettings(**options))
        return json.dumps(result, ensure_ascii=False)

    def process(self, image, state, started, options):
        rect = dict(hwnd=1, left=0, top=0, width=image.width, height=image.height)
        stage = state.get("stage") or "idle"
        update = self.pipeline.process(image, state, stage, rect, started, "PP-OCRv4 + ML Kit", options,
                                       captured_at=started, captured_in_foreground=False)
        ev = update.ev_data or {}
        return dict(**display_metrics(state, ev, update.action_hints, update.spent),
                    target=row_target(stage, update.action_hints),
                    head=update.head, detail=update.detail, color=update.color,
                    tier=update.tier_name, agent=AGENT_NAMES.get(update.agent_mode, ""),
                    stage=stage, timer=update.timer, round=update.round_num,
                    total=ev.get("ev_total"), limit=ev.get("max_bid"), spent=update.spent,
                    clues=update.text_clues, logged=update.logged,
                    hints=[h.label for h in update.action_hints if not h.secondary],
                    period=round(1000 * scan_period(stage, update.timer)))

    def self_test(self):
        import highspy
        model = highspy.Highs()
        model.setOptionValue("output_flag", False)
        model.setOptionValue("threads", 1)
        model.addCol(1.0, 0.0, 10.0, 0, [], [])
        model.changeColIntegrality(0, highspy.HighsVarType.kInteger)
        model.addRow(2.5, highspy.kHighsInf, 1, [0], [1.0])
        model.run()
        if model.getModelStatus() != highspy.HighsModelStatus.kOptimal or model.getSolution().col_value[0] != 3:
            raise RuntimeError("HiGHS 整数求解校验失败")
        state = dict(stage="buy", round_num=3,
                     board=dict(items=[], unknown_cells=120, revealed_cells=0, dark_cells=[]))
        for key in ("1207", "exact_calc"):
            self.engine.set_strategy(key)
            result = self.engine.evaluate_board(state, ["所有藏品占格每格的均价为50,000"], tier="vip")
            if not result or result.get("strategy_id") != key or result.get("ev_total", 0) <= 0:
                raise RuntimeError(f"{key} 估值校验失败")
        return f"自检通过 · OCR 已响应，图鉴 {len(self.engine.all_items)} 件，两套策略均可运行"
