"""Materialize the pinned advisor modules and data used on Android."""
import argparse
from pathlib import Path
import subprocess
import tempfile

REVISION = "04945b788c3d5988072a898c6a06b4e2a4917afc"
URL = "https://github.com/Wuwang777/zzz-auction.git"
DEST = Path(__file__).resolve().parents[1] / ".mobile-deps/python"
MODULES = """
__init__ action_hints agents catalog clues confirmation contracts conversion events exact_calc_engine
pipeline resources settings settlement_board storage strategies tier_rules valuation
vision_features vision/cache vision/merge vision/parse executor/coords executor/hints
""".split()


def prepare(repo):
    def git(*args):
        return subprocess.check_output(["git", "-C", str(repo), *args])

    def write(path, data):
        out = DEST / path
        out.parent.mkdir(parents=True, exist_ok=True)
        if not out.exists() or out.read_bytes() != data:
            out.write_bytes(data)

    paths = [f"auction_advisor/{mod}.py" for mod in MODULES]
    paths += ["auction_advisor/solver", "auction_advisor/calc_exact",
              "assets/strategies", "assets/templates/features.npz", "assets/catalog/items.csv"]
    selected = git("ls-tree", "-r", "--name-only", REVISION, "--", *paths).decode().splitlines()
    if not set(paths[:len(MODULES)]).issubset(selected):
        raise RuntimeError("Incomplete PC engine")
    for path in selected:
        data = git("show", f"{REVISION}:{path}")
        if path.endswith("/exact_calc_engine.py"):
            # Read-only diagnostic after PC has finalized price, costs and cap.
            # Never retain the sample arrays in the match history.
            marker = b"    return dict(\n        tier=eff_tier,"
            if data.count(marker) != 1:
                raise RuntimeError("Unexpected exact result format")
            data = data.replace(marker, b"""
    if samples is not None and max_bid > 0 and ess >= 10:
        mobile_weights = np.asarray(samples[1], dtype=float)
        mobile_values = np.asarray(samples[0], dtype=float)
        if mobile_weights.sum() > 0:
            dark_components["mobile_break_even"] = float(
                mobile_weights[mobile_values >= max_bid + costs].sum() / mobile_weights.sum())
""" + marker)
        if path.endswith("/calculator_model.py"):
            # NumPy 1.26 on Android rejects unsigned counts in bincount.
            # Board area is 0..120, so converting the index to intp is lossless.
            for arg in (b"cells", b"areas"):
                data = data.replace(b"np.bincount(" + arg + b",",
                                    b"np.bincount(" + arg + b".astype(np.intp, copy=False),")
        write(path, data)
    rec_name = "ch_PP-OCRv4_rec_infer.onnx"
    write("../models/" + rec_name, git("show", f"{REVISION}:assets/models/{rec_name}"))
    # The desktop initializers eagerly import Win32 and the desktop OCR backends.
    for package in ("assets", "auction_advisor/vision", "auction_advisor/executor"):
        write(f"{package}/__init__.py", b"")
    write("auction_advisor/executor/click.py", b"""def capture_action_patches(*args):
    raise RuntimeError("Desktop mouse input is unavailable on Android")
""")
    print(f"Prepared {len(selected)} files from {REVISION}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--repo", type=Path)
    args = parser.parse_args()
    if args.repo:
        prepare(args.repo)
    else:
        with tempfile.TemporaryDirectory() as tmp:
            subprocess.run(["git", "init", "-q", tmp], check=True)
            subprocess.run(["git", "-C", tmp, "fetch", "--depth=1", URL, REVISION], check=True)
            prepare(tmp)
