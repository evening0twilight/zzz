"""Replay the three reported Android clue-auction frames as a single session.

Invoke with the first auction, its single-card reveal, then round two. Requires
the same host environment as check_purchase.py. Images are not bundled.
"""
import argparse
import json
from pathlib import Path
from tempfile import TemporaryDirectory

from PIL import Image

from check_purchase import LocalReader
from mobile_advisor import Advisor, normalize_frame


def check(paths, loops):
    frames = []
    for path in paths:
        with Image.open(path) as source:
            image = source.convert("RGBA")
            frames.append((image.tobytes(), *image.size, image.width * 4))
    expected = [
        (1, 3, 3000, 32400, 3088500, [(4400, 6600), (1400, 2800), (1800, 3600)]),
        (1, 5, 5199, 32400, 3088500, [(4400, 6600), (0, None), (0, None)]),
        (2, 2, 10400, 320400, 5925500, [(2200, 4400)] * 3),
    ]
    with TemporaryDirectory() as history:
        advisor = Advisor(history, LocalReader())
        for frame, ref in zip(frames, expected):
            parsed = advisor.vision.parse_screen(normalize_frame(*frame), advisor.ocr)
            values = tuple(parsed[k] for k in ("round_num", "timer", "spent", "est_low", "est_high"))
            assert parsed["stage"] == "clue_bid" and values == ref[:5], (parsed["stage"], values)
            assert [(c["cur_bid"], c["next_bid"]) for c in parsed["clue_bids"]] == ref[5]
            assert not any(c["btn_enabled"] for c in parsed["clue_bids"])
            print(values, ref[5])
        for strategy in ("1207", "exact_calc"):
            advisor.reset()
            # Repeated transitions exercise the OCR cache and match session.
            for n in range(loops):
                for frame, ref in zip(frames, expected):
                    result = json.loads(advisor.scan(*frame, json.dumps({"strategy": strategy})))
                    assert result["stage"] == "clue_bid" and result["round"] == ref[0], result
                    assert result["estLow"] == ref[3] and result["estHigh"] == ref[4], result
                    assert result["target"] is None and not result["hints"], result
                    assert result["total"] is not None and result["limit"] is not None, result
                    if n == 0:
                        print(strategy, result["round"], result["spent"], result["head"], flush=True)
            print(strategy, "frames", loops * len(frames), flush=True)
        advisor.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("screens", nargs=3, type=Path)
    parser.add_argument("--loops", type=int, default=1)
    args = parser.parse_args()
    check(args.screens, args.loops)
