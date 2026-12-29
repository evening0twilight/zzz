"""Offline diagnostic only. Never imported or packaged by the Android application."""
import argparse
from dataclasses import asdict
import json
import numpy as np
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
import time

from replay_mobile import Advisor, replay
from auction_advisor import exact_calc_engine as engine
from auction_advisor.calc_exact import calculator_live as live


def sample_snapshot(path, values, solve, write):
    """Share search samples only. Check identical search inputs before reuse."""
    state, limits, budget = values
    key = json.dumps([engine._state_solve_key(state, budget), limits],
                     default=lambda x: x.tolist() if hasattr(x, "tolist") else str(x))
    if write:
        result = solve(*values)
        path.write_text(json.dumps([key, asdict(result)], default=lambda x: x.tolist()))
        return result
    reference, obj = json.loads(path.read_text())
    if key != reference:
        raise ValueError(f"Different board, limits or search parameters: {path}")
    if obj["distribution"]:
        obj["distribution"] = live.PriceDistribution(**obj["distribution"])
    if obj["samples"]:
        obj["samples"] = tuple(np.asarray(x) if x is not None else None for x in obj["samples"])
    return live.SearchResult(**obj)


def fixed_work():
    # Isolate device speed from the rules. Run the same first six seeded
    # trials and up to one grouped model per board, without a wall-clock cut
    # in the middle of a trial. Keep the original weights and early exits.
    trial, grouped = live.partial_trials, live.grouped_price_draws
    live.monotonic = lambda: 0.0
    def limited_trials(*args, **kwargs):
        if kwargs["seed"] >= 43081 + 6:
            raise TimeoutError
        return trial(*args, **kwargs)

    def limited_models(*args, **kwargs):
        if limited_models.used:
            raise live.SearchStopped
        limited_models.used = True
        return grouped(*args[:7], time.monotonic() + 5, *args[8:], **kwargs)

    live.partial_trials = limited_trials
    live.grouped_price_draws = limited_models


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("data", type=Path)
    parser.add_argument("--fixed-work", action="store_true")
    samples = parser.add_mutually_exclusive_group()
    samples.add_argument("--export-samples", type=Path)
    samples.add_argument("--use-samples", type=Path)
    args = parser.parse_args()
    if args.fixed_work:
        fixed_work()
    folder = args.export_samples or args.use_samples
    if folder:
        folder.mkdir(exist_ok=True, parents=True)
    solve = engine._run_solve_board_cached
    def log(*values):
        live.grouped_price_draws.used = False
        start = time.monotonic()
        result = (sample_snapshot(folder / (name + ".json"), values, solve,
                                  args.export_samples is not None) if folder else solve(*values))
        print(json.dumps([name, round(time.monotonic()-start, 3), result.layouts, result.draws,
                          getattr(result.distribution, "reliability_source", "-"), result.band,
                          result.finished], default=str), file=sys.stderr, flush=True)
        return result
    engine._run_solve_board_cached = log
    with TemporaryDirectory() as history:
        advisor = Advisor(history, None)
        for path in sorted(args.data.rglob("*_log.json")):
            name = path.parent.name + "_" + path.stem[:-4]
            replay(advisor, path, "exact_calc")
        advisor.close()


if __name__ == "__main__":
    main()
