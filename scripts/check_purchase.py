"""Regression test for the supplied first-round 1,000-coin purchase screen.

Set PYTHONPATH as for test_mobile and install onnxruntime==1.22.0.
The caller provides the screenshot. It is not stored or packaged.
"""
import argparse
import json
from pathlib import Path
from tempfile import TemporaryDirectory

import numpy as np
import onnxruntime as ort
from PIL import Image
from mobile_advisor import Advisor


class LocalReader:
    def __init__(self):
        model = Path(__file__).resolve().parents[1] / ".mobile-deps/models/ch_PP-OCRv4_rec_infer.onnx"
        config = ort.SessionOptions()
        config.intra_op_num_threads = 2
        self.model = ort.InferenceSession(str(model), config, providers=["CPUExecutionProvider"])
        self.chars = [""] + self.model.get_modelmeta().custom_metadata_map["character"].split("\n") + [" "]

    def readLine(self, raw, width):
        image = np.frombuffer(raw, "<f4").reshape(1, 3, 48, width)
        scores = self.model.run(None, {"x": image})[0][0]
        ids = scores.argmax(axis=1)
        keep = (ids > 0) & (ids != np.r_[-1, ids[:-1]])
        confidence = float(scores.max(axis=1)[keep].mean()) if keep.any() else 0
        return json.dumps(["".join(self.chars[i] for i in ids[keep]), confidence])

    def recognize(self, *_):
        # No Android ML Kit on host. All text must come from the PC model.
        return "[]"


def check(path):
    with TemporaryDirectory() as temp, Image.open(path) as source:
        advisor = Advisor(temp, LocalReader())
        for width in (1280, 2400):
            image = source.convert("RGBA").resize((width, round(width * source.height / source.width)))
            for strategy in ("1207", "exact_calc"):
                advisor.reset()
                result = json.loads(advisor.scan(image.tobytes(), *image.size, width*4,
                                                 json.dumps(dict(strategy=strategy))))
                assert result["stage"] == "buy" and result["round"] == 1
                assert (result["estLow"], result["estHigh"]) == (39000, 430650)
                assert (result["slot"], result["price"]) == (1, 1000)
                assert "最高品质" in result["offer"]
                assert result["target"]["slot"] == 1 and len(result["target"]["rect"]) == 4
                assert result["limit"] > result["estHigh"]
                assert result["warning"] and result["rate"] is None
                print(width, strategy, result["head"], result["total"], result["limit"])
        advisor.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("image", type=Path)
    check(parser.parse_args().image)
