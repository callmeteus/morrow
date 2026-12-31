"""Build swipes of any language out of pieces of real human swipes.

python stitch.py train PART PARTS COUNT OUT_PREFIX SRC.npz...      -> data/big style arrays
python stitch.py test SENTENCES.json COUNT OUT.txt SRC.npz...      -> benchmark lines plus OUT.txt.ctx

Like joining recorded sounds into new speech: every letter of the wanted word comes, with its turn, speed and
sloppiness, from a real swipe that crossed the same three keys in the same order. Cuts are made halfway between two
letters, where the finger moves straight. SWIPE_WORDS is the word list to draw from (word<TAB>frequency). The source people for the test are never the source people for training.
"""
import collections
import json
import os
import re
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import swipelib as S  # noqa: E402

LAYOUT = S.Layout(os.path.join(HERE, "layouts", "qwerty.tsv"))
U = LAYOUT.unit
XY = LAYOUT.geom[:, :2]
MAX_MISS = 0.9  # key widths between a letter and the finger, past this the source swipe is not used


def align(path, aspect, labels, lens):
    """Index of the trace point that visits each letter (least squared distance, in order)."""
    n, steps = path.shape[:2]
    kmax = int(lens.max())
    keys = np.where(labels[:, :kmax] < 0, 0, labels[:, :kmax])
    kx = XY[keys, 0] * U
    ky = XY[keys, 1] * U * aspect[:, None]
    dist = ((path[:, None, :, 0] - kx[:, :, None]) ** 2 + (path[:, None, :, 1] - ky[:, :, None]) ** 2).astype(np.float32)
    dist[:, 0, 1:] += 1e3  # the first letter is the start, the last one is the end
    dist[np.arange(n), lens - 1, :-1] += 1e3
    back = np.zeros((n, kmax, steps), np.int16)
    cost = dist[:, 0]
    costs = [cost]
    for k in range(1, kmax):
        best = np.minimum.accumulate(cost, 1)
        new = cost <= best
        at = np.maximum.accumulate(np.where(new, np.arange(steps), 0), 1)
        prev = np.concatenate([np.full((n, 1), 1e6, np.float32), best[:, :-1]], 1)
        back[:, k, 1:] = at[:, :-1]
        cost = prev + dist[:, k]
        costs.append(cost)
    out = np.full((n, kmax), -1, np.int16)
    rows = np.arange(n)
    now = np.full(n, steps - 1)
    for k in range(kmax - 1, -1, -1):
        live = lens > k
        now = np.where(live & (lens - 1 > k), back[rows, min(k + 1, kmax - 1), now], now)
        out[live, k] = now[live]
    worst = np.zeros(n)
    for k in range(kmax):
        live = lens > k
        d = dist[rows, k, out[:, k]]
        worst[live] = np.maximum(worst[live], np.where(d >= 1e3, d - 1e3, d)[live])
    return out, np.sqrt(worst)


class Bank:
    """Pieces of real swipes, found by the keys before, at, and after them."""

    def __init__(self, files, part=0, parts=1):
        self.path, self.at, self.lens, self.where = [], [], [], collections.defaultdict(list)
        total = 0
        for f in files:
            z = np.load(f)
            pick = slice(part, None, parts)
            path, aspect, labels, lens = z["path"][pick], z["aspect"][pick], z["labels"][pick], z["lens"][pick].astype(int)
            ok = lens > 1
            path, aspect, labels, lens = path[ok], aspect[ok], labels[ok], lens[ok]
            for i in range(0, len(lens), 8000):
                s = slice(i, i + 8000)
                at, worst = align(path[s], aspect[s], labels[s], lens[s])
                good = worst < MAX_MISS
                p = path[s][good].copy()
                p[:, :, 0] /= U
                p[:, :, 1] /= (U * aspect[s][good])[:, None]  # 0..1 of the letter area, so boards can be mixed
                self.path.append(p)
                self.at.append(np.pad(at[good], ((0, 0), (0, 30 - at.shape[1])), constant_values=-1))
                for r, (lab, n) in enumerate(zip(labels[s][good], lens[s][good])):
                    for k in range(n):
                        a = lab[k - 1] if k else -1
                        b = lab[k + 1] if k + 1 < n else -1
                        self.where[int(a), int(lab[k]), int(b)].append((total + r, k))
                total += int(good.sum())
        self.path, self.at = np.concatenate(self.path), np.concatenate(self.at)
        self.pace = np.median(self.path[:, 1:, 2], axis=1) + 1e-3

    def make(self, rng, keys):
        """(points in 0..1, ms) for a key sequence, or None when some piece never happened in the source."""
        spots = [self.where.get((a, k, b)) for a, k, b in zip([-1] + keys[:-1], keys, keys[1:] + [-1])]
        if any(not s for s in spots):
            return None
        pace = self.pace[rng.integers(len(self.pace))]  # one person's speed for the whole word
        parts = []
        for k, s in enumerate(spots):
            r, j = s[rng.integers(len(s))]
            at, p = self.at[r], self.path[r]
            lo = 0 if k == 0 else (at[j - 1] + at[j]) // 2
            hi = p.shape[0] - 1 if k == len(keys) - 1 else (at[j] + at[j + 1]) // 2
            q = p[lo:hi + 1].astype(float).copy()
            q[:, 2] *= pace / self.pace[r]
            parts.append(q)
        for a, b in zip(parts, parts[1:]):  # close the gap by bending both sides a little
            gap = b[0, :2] - a[-1, :2]
            a[:, :2] += gap / 2 * np.linspace(0, 1, len(a))[:, None] ** 2
            b[:, :2] -= gap / 2 * np.linspace(1, 0, len(b))[:, None] ** 2
        pts = np.concatenate([parts[0]] + [q[1:] for q in parts[1:]])
        t = np.cumsum(np.maximum(pts[:, 2], 0))
        return pts[:, :2], t - t[0]


def loop(pts, t, spot, rng, turns):
    """Add small circles at one point of a swipe, the way people double a letter."""
    n = 14 * turns
    r = rng.uniform(0.25, 0.55)
    start, way = rng.uniform(0, 2 * np.pi), rng.choice([-1, 1])
    a = start + way * np.linspace(0, 2 * np.pi * turns, n)
    ring = np.stack([np.cos(a) - np.cos(start), np.sin(a) - np.sin(start)], 1) * [r * 0.1, r * 0.26]
    dt = np.linspace(0, rng.uniform(160, 420) * turns, n)
    return (np.concatenate([pts[:spot], pts[spot] + ring, pts[spot + 1:]]),
            np.concatenate([t[:spot], t[spot] + dt, t[spot + 1:] + dt[-1]]))


def resample(pts, t, aspect):
    x, y = pts[:, 0] * U, pts[:, 1] * U * aspect
    s = np.concatenate([[0], np.cumsum(np.hypot(np.diff(x), np.diff(y)))])
    at = np.linspace(0, 1, S.T_STEPS) * s[-1]
    q = s + np.arange(len(s)) * 1e-9
    tt = np.interp(at, q, t)
    return np.stack([np.interp(at, q, x), np.interp(at, q, y), np.maximum(np.diff(tt, prepend=tt[0]), 0)], 1)


def doubled(word):
    """Places (in the key sequence) whose letter is written twice."""
    raw = [k for ch in word if (k := LAYOUT.fold(ch)) >= 0]
    out, i = set(), -1
    for j, k in enumerate(raw):
        if j and raw[j - 1] == k:
            out.add(i)
        else:
            i += 1
    return out


def train(part, parts, count, out, files):
    rng = np.random.default_rng(100 + part)
    bank = Bank(files, part, parts)
    words, freq = [], []
    for line in open(os.environ["SWIPE_WORDS"], encoding="utf-8"):
        w, f = line.rstrip("\n").split("\t")[:2]
        k = LAYOUT.word_keys(w)
        if k and 2 <= len(k) <= 20 and int(f) >= 40:
            words.append((w, k))
            freq.append(int(f))
    freq = np.array(freq, float)
    # Half the draws follow common words, half are spread over the whole list.
    odds = [2.0 ** (freq / d) for d in (10.0, 40.0)]
    draws = np.concatenate([rng.choice(len(words), count // 2, p=o / o.sum()) for o in odds])
    path, aspects, labels, lens, missing = [], [], [], [], 0
    for i in draws:
        w, k = words[i]
        made = bank.make(rng, k)
        if made is None:
            missing += 1
            continue
        pts, t = made
        twice = doubled(w)
        if twice and rng.random() < 0.35:
            spot = sorted(twice)[rng.integers(len(twice))]
            near = np.hypot((pts[:, 0] - XY[k[spot], 0]) * 10, (pts[:, 1] - XY[k[spot], 1]) * 3.8)
            pts, t = loop(pts, t, int(near.argmin()), rng, int(rng.choice([1, 1, 2])))
        a = rng.uniform(0.36, 0.5)
        path.append(resample(pts, t, a).astype(np.float32))
        aspects.append(a)
        labels.append(np.array(k + [-1] * (30 - len(k)), np.int8))
        lens.append(len(k))
    np.savez(f"{out}.{part}.npz", path=np.stack(path), aspect=np.array(aspects, np.float32), labels=np.stack(labels),
             lens=np.array(lens, np.int8))
    print(out, part, len(lens), "no piece for", missing, "source swipes", len(bank.path), flush=True)


def test(sentences, count, out, files):
    rng = np.random.default_rng(9)
    bank = Bank(files)
    made_n = missing = 0
    with open(out, "w", encoding="utf-8", newline="\n") as o, open(out + ".ctx", "w", encoding="utf-8", newline="\n") as c:
        for words in json.load(open(sentences, encoding="utf-8")):
            for i, w in enumerate(words):
                k = LAYOUT.word_keys(w)
                if not k or len(k) < 2:
                    continue
                made = bank.make(rng, k)
                if made is None:
                    missing += 1
                    continue
                pts, t = made
                o.write(f"{w}\t0.385\t" + ";".join(f"{x:.5f},{y:.5f},{q:.0f}" for (x, y), q in zip(pts, t)) + "\n")
                c.write(" ".join(words[:i]) + "\n")
                made_n += 1
            if made_n >= count:
                break
    print(out, made_n, "no piece for", missing, flush=True)


if __name__ == "__main__":
    if sys.argv[1] == "train":
        train(int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4]), sys.argv[5], sys.argv[6:])
    else:
        test(sys.argv[2], int(sys.argv[3]), sys.argv[4], sys.argv[5:])
