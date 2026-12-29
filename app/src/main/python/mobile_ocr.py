"""Read the fixed auction rows with the upstream PP-OCRv4 model.

Coordinates here are relative to the unmodified VisionAnalyzer crops at 1280x720.
Other panels (and unrecognized layouts) still use the bundled ML Kit detector.
"""
from functools import lru_cache
import json
import re

import numpy as np
from PIL import Image

STAGES = ("线索购买", "线索拍卖", "公共线索", "抢拍阶段", "出价阶段")


class AndroidOcr:
    def __init__(self, bridge):
        self.bridge = bridge
        self.read = lru_cache(maxsize=72)(self._read)

    def _read(self, size, rgb):
        width = round(48 * size[0] / size[1])
        scaled = Image.frombytes("RGB", size, rgb).resize((width, 48), Image.Resampling.BILINEAR)
        tensor = np.zeros((3, 48, max(320, width)), dtype="<f4")
        tensor[:, :, :width] = np.asarray(scaled)[:, :, ::-1].transpose(2, 0, 1).astype(np.float32) / 127.5 - 1
        text, score = json.loads(self.bridge.readLine(tensor.tobytes(), tensor.shape[2]))
        return re.sub(r"\s+", "", text).replace("轮廊", "轮廓"), score

    def _line(self, image, box, threshold=0.65):
        left, top, right, bottom = box
        crop = image.crop(box)
        text, score = self.read(crop.size, crop.tobytes())
        if score < threshold or not text:
            return None
        return ([[left, top], [right, top], [right, bottom], [left, bottom]], text, score)

    def _header(self, image):
        stage = self._line(image, (572, 0, 716, 45))
        if not stage or not any(label in stage[1] for label in STAGES):
            return None
        result = [stage]
        for box, pattern in [
            ((383, 1, 500, 40), r"第\d回合|最终拍卖"),
            ((522, 8, 558, 39), r"^\d{1,2}$"),
            ((230, 89, 495, 121), r"\d[~～]\d"),
            ((768, 85, 988, 122), r"投入.*\d"),
        ]:
            item = self._line(image, box)
            if item and re.search(pattern, item[1]):
                result.append(item)
        return result

    def _bids(self, image):
        # The winning reveal may have just one row. Never carry prices or
        # bidder icons over from a previous scan of the other two rows.
        pixels = np.asarray(image)
        result = []
        for index in range(3):
            y = index * 145
            if pixels[y+5:y+135].max() < 65:
                continue
            # Fall back to detection for multiline text and unusual layouts.
            if (pixels[y+42:y+63, 10:295].max(axis=2) > 150).sum() > 12:
                return None
            title = self._line(image, (8, y+10, 305, y+41))
            if not title:
                return None
            result.append(title)
            for box in ((35, y+70, 110, y+103), (87, y+107, 165, y+134)):
                l, t, r, b = box
                if pixels[t:b, l:r].max() < 110:
                    continue
                number = self._line(image, box)
                if not number or not re.fullmatch(r"\d+(?:[,，.．]\d{3})*", number[1]):
                    return None
                result.append(number)
            bidder = self._line(image, (8, y+70, 37, y+101))
            if bidder and re.fullmatch("[234]P", bidder[1]):
                result.append(bidder)
        return result

    def _offers(self, image):
        result = []
        for index in range(3):
            top = 145 * index
            button = self._line(image, (199, top+104, 260, top+138))
            if not button or button[1] != "购买":
                # Purchased, limited, or animating. Let the detector find status badges.
                return None
            # Two or three lines are possible. Split at dark gaps, never merge
            # the price or the purchase button into the question text.
            area = np.asarray(image)[top+6:top+84, 9:314]
            rows = np.flatnonzero((area.max(axis=2) > 146).sum(axis=1) >= 3)
            lines = np.split(rows, np.flatnonzero(np.diff(rows) > 4) + 1)
            parts = []
            for line in lines:
                if len(line) < 6:
                    continue
                y0 = top + 6 + int(line[0])
                y1 = top + 7 + int(line[-1])
                pad = max(2, (27 - (y1-y0)) // 2)
                part = self._line(image, (10, y0-pad, 314, y1+pad))
                if not part:
                    return None
                parts.append(part)
            price = self._line(image, (82, top+105, 162, top+136))
            if not parts or not price or not re.fullmatch(r"免费|[0-9.,，．]+", price[1]):
                return None
            result.extend([*parts, price, button])
        for box in ((50,447,167,480), (164,490,258,533)):
            item = self._line(image, box)
            if item:
                result.append(item)
        return result

    def __call__(self, pixels, use_det=True):
        image = Image.fromarray(pixels)
        if hasattr(self.bridge, "readLine"):
            if not use_det:
                return [self.read(image.size, image.tobytes())], None
            if image.size == (1040, 125):
                lines = self._header(image)
                if lines:
                    # Preserve agent evidence outside the fixed status fields.
                    extra = self._detect(image)
                    for box, text, score in extra:
                        cx = sum(p[0] for p in box) / 4
                        cy = sum(p[1] for p in box) / 4
                        if (cy < 48 and not 383 <= cx <= 716) or 48 <= cy < 80:
                            lines.append((box, text, score))
                        elif cy >= 80 and (("投入" in text and not any("投入" in t for _, t, _ in lines))
                                            or (re.search("[~～]", text) and not any(re.search("[~～]", t) for _, t, _ in lines))):
                            lines.append((box, text, score))
                    return lines, None
            if image.size == (315, 540):
                offers = self._offers(image)
                if offers:
                    return offers, None
            if image.size == (305, 440):
                bids = self._bids(image)
                if bids is not None:
                    return bids, None
        lines = self._detect(image)
        if not use_det:
            return [(text, score) for _, text, score in lines], None
        return lines, None

    def _detect(self, image):
        return json.loads(self.bridge.recognize(image.convert("RGBA").tobytes(), image.width, image.height))
