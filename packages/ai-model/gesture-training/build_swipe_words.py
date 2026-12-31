"""Builds the Portuguese and English swipe vocabulary shipped with the keyboard.

  python -I build_swipe_words.py --sentences cv_pt.jsonl brspeech.jsonl --english cv_en.jsonl \
      --adjust word_adjust.tsv --out ../../app/aosp-base/java/res/raw

Input : the Android pt_BR and en_US word lists in this repository, plus transcripts of spoken Portuguese and English
        (JSON lines with a "text" field). Android's list knows the words, the transcripts know how people really talk.
Output: swipe_words.tsv  word<TAB>frequency (0..255)<TAB>lean. One frequency point is worth 0.06 nats in the decoder
                         (freqWeight) and mixes both languages in equal parts. The lean is how much more likely the word is
                         in English than in Portuguese, in hundredths of a nat (negative = Portuguese). SwipeRescorer uses it
                         to follow the language of the sentence, so neither language takes words from the other.
        swipe_pairs.tsv  previous<TAB>word<TAB>bonus in hundredths of a nat, for pairs seen at least twice.

--adjust takes word<TAB>points lines that raise or lower single Portuguese words, for example from a comparison with another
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
ENGLISH_WORD = re.compile(r"[a-z]+(?:'[a-z]+)?")
NATS_PER_POINT = 0.06       # must match SwipeEngine freqWeight
ANDROID_NATS = 0.055        # nats per frequency point in the Android lists
SPOKEN_SHARE = 0.5          # weight of the transcripts in the blend
MIN_ANDROID = 45            # rarer dictionary words cost accuracy and memory without helping
MIN_ENGLISH = 60
RARE = 1e-9                 # share of a word in the language that lacks it
MAX_LEAN = 999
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


def english_words(path):
    """English words as {lower case: (share, spelling)}, with their word pair rows."""
    android = android_list("en_US")
    text = {tuple(ENGLISH_WORD.findall(json.loads(line)["text"].lower().replace("\u2019", "'")))
            for line in open(path, encoding="utf-8")}
    spoken = collections.Counter(w for s in text for w in s)
    total = sum(spoken.values())
    mass = sum(math.exp(ANDROID_NATS * f) for f in android.values())
    out = {}
    for w in sorted(set(android) | {w for w, n in spoken.items() if n >= 3}):
        if len(w) < 2 or android.get(w, MIN_ENGLISH) < MIN_ENGLISH:
            continue
        p = SPOKEN_SHARE * spoken[w.lower()] / total
        p += (1 - SPOKEN_SHARE) * (math.exp(ANDROID_NATS * android[w]) / mass if w in android else 1e-8)
        if p > out.get(w.lower(), (0,))[0]:
            out[w.lower()] = (p, w)
    return out, pair_rows(sorted(text), spoken, total)


def pair_rows(text, spoken, total):
    """{(previous, word): bonus} for the pairs seen at least PAIR_MIN times."""
    pairs = collections.Counter()
    for s in text:
        pairs.update(zip(["<s>"] + list(s), s))
    rows = {}
    for (v, w), n in pairs.items():
        if n < PAIR_MIN:
            continue
        bonus = min(PAIR_CAP, PAIR_WEIGHT * math.log(1 + n / (PAIR_SMOOTHING * spoken[w] / total)))
        rows[v, w] = round(100 * bonus)
    return rows


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--sentences", nargs="+", required=True)
    ap.add_argument("--english", required=True)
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

    if a.adjust:
        for line in open(a.adjust, encoding="utf-8"):
            w, points = line.rstrip("\n").split("\t")
            freq[w] = freq.get(w, 60) + int(points)

    english, english_pairs = english_words(a.english)
    portuguese = {}
    for w, f in sorted(freq.items(), key=lambda x: (-x[1], x[0])):
        portuguese.setdefault(w.lower(), (math.exp((max(1, min(255, f)) - 255) * NATS_PER_POINT - 3.0), w))
    rows = []
    for key in set(portuguese) | set(english):
        pt, en = portuguese.get(key, (RARE, key)), english.get(key, (RARE, key))
        mixed = round(255 + (math.log(pt[0] + en[0]) + 3.0) / NATS_PER_POINT)
        lean = round(100 * math.log(en[0] / pt[0]))
        rows.append((max(pt, en)[1], max(1, min(255, mixed)), max(-MAX_LEAN, min(MAX_LEAN, lean))))
    with open(os.path.join(a.out, "swipe_words.tsv"), "w", encoding="utf-8", newline="\n") as out:
        for w, f, lean in sorted(rows, key=lambda x: (-x[1], x[0])):
            out.write(f"{w}\t{f}\t{lean}\n")

    pairs = pair_rows(text, spoken, total)
    for pair, bonus in english_pairs.items():
        pairs[pair] = max(bonus, pairs.get(pair, 0))
    with open(os.path.join(a.out, "swipe_pairs.tsv"), "w", encoding="utf-8", newline="\n") as out:
        for (v, w), bonus in sorted(pairs.items()):
            out.write(f"{v}\t{w}\t{bonus}\n")
    print(f"{len(rows)} words, {len(pairs)} pairs from {total} spoken Portuguese words")


if __name__ == "__main__":
    main()
