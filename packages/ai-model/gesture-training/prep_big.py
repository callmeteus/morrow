"""Stream one part of a swipe .jsonl into small arrays: finger path and elapsed time only.

python prep_big.py IN.jsonl LAYOUT.tsv OUT_PREFIX PART PARTS

The trainer rebuilds the other input features on the GPU. Reading by byte range keeps memory low: the first
version of this step loaded the whole file and froze the PC.
"""
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import swipelib as S  # noqa: E402

src, layout_path, out, part, parts = sys.argv[1], sys.argv[2], sys.argv[3], int(sys.argv[4]), int(sys.argv[5])
layout = S.Layout(layout_path)
size = os.path.getsize(src)
start, end = size * part // parts, size * (part + 1) // parts
grid = np.linspace(0, 1, S.T_STEPS)
paths, aspects, labels, lens = [], [], [], []
with open(src, "rb") as f:
    if start:
        f.seek(start - 1)
        f.readline()
    while f.tell() < end:
        line = f.readline()
        if not line:
            break
        r = json.loads(line)
        keys = layout.word_keys(r["word"])
        d = r["data"]
        if not keys or len(keys) > 30 or len(d) < 2:
            continue
        aspect = r["canvas_height"] / r["canvas_width"]
        x = np.array([p["x"] for p in d]) * layout.unit
        y = np.array([p["y"] for p in d]) * layout.unit * aspect
        t = np.array([p["t"] for p in d], float)
        s = np.concatenate([[0], np.cumsum(np.hypot(np.diff(x), np.diff(y)))])
        if s[-1] < 1e-6:
            continue
        # Resample by finger path length, like trace_to_input. Tiny slopes keep the lookup strictly increasing.
        at = grid * s[-1]
        q = s + np.arange(len(s)) * 1e-9
        px, py, pt = np.interp(at, q, x), np.interp(at, q, y), np.interp(at, q, t - t[0])
        paths.append(np.stack([px, py, np.maximum(np.diff(pt, prepend=pt[0]), 0)], 1).astype(np.float32))
        aspects.append(aspect)
        labels.append(np.array(keys + [-1] * (30 - len(keys)), np.int8))
        lens.append(len(keys))
np.savez(f"{out}.{part}.npz", path=np.stack(paths), aspect=np.array(aspects, np.float32), labels=np.stack(labels),
         lens=np.array(lens, np.int8))
print(out, part, len(lens), flush=True)
