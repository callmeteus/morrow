"""Builds the Portuguese swipe vocabulary shipped with the keyboard.

  python -I build_swipe_words.py --sentences cv_pt.jsonl brspeech.jsonl --out ../app/aosp-base/java/res/raw

Input : the Android pt_BR and en_US word lists in this repository, plus transcripts of spoken Portuguese (JSON lines
        with a "text" field). Android's list knows the words, the transcripts know how people really talk.
Output: swipe_words.tsv  word<TAB>frequency (0..255). One point is worth 0.06 nats in the decoder (freqWeight).
        swipe_pairs.tsv  previous<TAB>word<TAB>bonus in hundredths of a nat, for pairs seen at least twice.

--adjust takes word<TAB>points lines that raise or lower single words, for example from a comparison with another
keyboard. --skip-hash N leaves out sentences reserved for tuning and testing (the first N by sha256 of the words).
"""
import argparse
import collections
import gzip
import hashlib
import json
import math
import os
import re

HERE = os.path.dirname(os.path.abspath(__file__))
DICTIONARIES = os.path.join(HERE, "..", "..", "app", "aosp-base", "dictionaries")
WORD = re.compile(r"[a-zà-ÿ]+(?:-[a-zà-ÿ]+)*")
NATS_PER_POINT = 0.06       # must match SwipeEngine freqWeight
ANDROID_NATS = 0.055        # nats per frequency point in the Android lists
SPOKEN_SHARE = 0.5          # weight of the transcripts in the blend
MIN_ANDROID = 45            # rarer dictionary words cost accuracy and memory without helping
ENGLISH_WORDS = 4000
ENGLISH_TOP = 90            # below everyday Portuguese, so English never steals a common word
PAIR_WEIGHT, PAIR_SMOOTHING, PAIR_CAP, PAIR_MIN = 0.6, 60, 5.0, 2


def android_list(locale):
    """Words of an Android "combined" list with their frequency; blocked words (frequency 0) are left out."""
    out = {}
    path = os.path.join(DICTIONARIES, f"{locale}_wordlist.combined.gz")
    for line in gzip.open(path, "rt", encoding="utf-8"):
        m = re.match(r" word=([^,]+),f=(\d+)", line)
        if m and int(m[2]) > 0 and all(c.isalpha() or c in "-'" for c in m[1]):
            out[m[1]] = max(out.get(m[1], 0), int(m[2]))
    return out


def sentences(paths, skip):
    """Distinct sentences as word lists, without the `skip` first ones by hash of the first file."""
    out, seen = [], set()
    for n, path in enumerate(paths):
        found = []
        for line in open(path, encoding="utf-8"):
            words = WORD.findall(json.loads(line)["text"].lower())
            key = " ".join(words)
            if words and key not in seen:
                seen.add(key)
                found.append((hashlib.sha256(key.encode()).hexdigest(), words))
        if n == 0 and skip:
            usable = sorted(f for f in found if 3 <= len(f[1]) <= 14)
            held = {h for h, _ in usable[:skip]}
            found = [f for f in found if f[0] not in held]
        out += [w for _, w in found]
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--sentences", nargs="+", required=True)
    ap.add_argument("--skip-hash", type=int, default=0)
    ap.add_argument("--adjust")
    ap.add_argument("--out", required=True)
    a = ap.parse_args()

    android = android_list("pt_BR")
    text = sentences(a.sentences, a.skip_hash)
    spoken = collections.Counter(w for s in text for w in s)
    total = sum(spoken.values())
    mass = sum(math.exp(ANDROID_NATS * f) for f in android.values())
    freq = {}
    for w in set(android) | {w for w, n in spoken.items() if n >= 3}:
        if android.get(w, MIN_ANDROID) < MIN_ANDROID:
            continue
        p = SPOKEN_SHARE * spoken[w] / total
        p += (1 - SPOKEN_SHARE) * (math.exp(ANDROID_NATS * android[w]) / mass if w in android else 1e-8)
        freq[w] = round(255 + (math.log(p) + 3.0) / NATS_PER_POINT)

    known = {w.lower() for w in freq}
    english = android_list("en_US")
    extra = sorted((w for w in english if w.islower() and w.isalpha() and len(w) > 2 and w not in known),
                   key=lambda w: (-english[w], w))[:ENGLISH_WORDS]
    for w in extra:
        freq[w] = max(50, round(ENGLISH_TOP - (english[extra[0]] - english[w]) * 0.9))

    if a.adjust:
        for line in open(a.adjust, encoding="utf-8"):
            w, points = line.rstrip("\n").split("\t")
            freq[w] = freq.get(w, 60) + int(points)

    with open(os.path.join(a.out, "swipe_words.tsv"), "w", encoding="utf-8", newline="\n") as out:
        for w, f in sorted(freq.items(), key=lambda x: (-x[1], x[0])):
            out.write(f"{w}\t{max(1, min(255, f))}\n")

    pairs = collections.Counter()
    for s in text:
        pairs.update(zip(["<s>"] + s, s))
    rows = []
    for (v, w), n in pairs.items():
        if n < PAIR_MIN:
            continue
        bonus = min(PAIR_CAP, PAIR_WEIGHT * math.log(1 + n / (PAIR_SMOOTHING * spoken[w] / total)))
        rows.append((v, w, round(100 * bonus)))
    with open(os.path.join(a.out, "swipe_pairs.tsv"), "w", encoding="utf-8", newline="\n") as out:
        for v, w, bonus in sorted(rows):
            out.write(f"{v}\t{w}\t{bonus}\n")
    print(f"{len(freq)} words, {len(rows)} pairs from {total} spoken words")


if __name__ == "__main__":
    main()
