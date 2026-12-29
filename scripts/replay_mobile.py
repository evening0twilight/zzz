"""Replay the same final-bid snapshot in different Python/HiGHS environments."""
import json
from pathlib import Path
from tempfile import TemporaryDirectory
from time import monotonic
import argparse

from PIL import Image
from mobile_advisor import Advisor, ScanSettings


def replay(advisor, path, strategy):
    record = json.loads(path.read_text(encoding="utf-8"))
    state = record.get("pre_auction")
    if not state or not state.get("board"):
        return
    state.update(stage="final_bid", round_num=5, bids=[record["max_bid_seen"]], timer=5)
    options = ScanSettings(tier=record["tier"], agent_mode=record["agent_mode"])
    advisor.reset()
    advisor.engine.set_strategy(strategy)
    session = advisor.session
    session.agent_fallback = options.agent_mode
    session._start_new_match()
    session.max_round_seen = 4
    session.text_clues = record["text_clues"][:]
    result = advisor.process(Image.new("RGB", (1280, 720)), state, monotonic(), options)
    assert list(result["clues"]) == record["text_clues"]
    print(json.dumps([record["match_id"], strategy, result["total"], result["limit"],
                      result["head"], result["hints"]], ensure_ascii=False), flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("backtest_data", type=Path)
    parser.add_argument("--strategy", choices=("1207", "exact_calc"), default="1207")
    args = parser.parse_args()
    with TemporaryDirectory() as directory:
        advisor = Advisor(directory, None)
        for path in sorted(args.backtest_data.rglob("*_log.json")):
            replay(advisor, path, args.strategy)
        advisor.close()
