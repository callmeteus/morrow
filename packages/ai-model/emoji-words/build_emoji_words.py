"""Builds the word to emoji list of the suggestion strip.

Sources: curated.txt (ours) and the names of emojibase-data (MIT), in Portuguese and English.

    python build_emoji_words.py --emojibase PATH_TO/emojibase-data --out ../../app/aosp-base/java/res/raw/emoji_words.tsv
"""
import argparse
import json
import os
import re

HERE = os.path.dirname(os.path.abspath(__file__))
LIMIT = 2
FLAG_GROUP = 9
COMPONENT_GROUP = 2
# Names of one word, or the animal in "rosto de gato" and "cat face".
NAMES = {
    "pt": [r"^(\S+)$", r"^rosto de (\S+)$"],
    "en": [r"^(\S+)$", r"^(\S+) face$"],
}
# Too common in plain sentences, or names that say little about the picture.
IGNORED = set(open(os.path.join(HERE, "ignored.txt"), encoding="utf8").read().split())


def main():
    """Writes one "word<TAB>emoji emoji" line for each word, the curated ones first."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--emojibase", required=True)
    parser.add_argument("--out", required=True)
    args = parser.parse_args()
    table = {}
    for line in open(os.path.join(HERE, "curated.txt"), encoding="utf8"):
        if line.startswith("#") or "=" not in line:
            continue
        emojis, words = line.split(" = ")
        for word in words.split():
            assert word not in table, f"{word} is listed twice"
            table[word] = emojis.split()
    named = {}
    for language, patterns in NAMES.items():
        path = os.path.join(args.emojibase, language, "data.json")
        for entry in json.load(open(path, encoding="utf8")):
            if entry.get("group") in (None, COMPONENT_GROUP, FLAG_GROUP):
                continue
            for pattern in patterns:
                match = re.match(pattern, entry["label"].lower())
                if match and len(match[1]) > 2 and match[1].replace("-", "").isalpha():
                    found = named.setdefault(match[1], [])
                    if entry["emoji"] not in found:
                        found.append(entry["emoji"])
    for word, emojis in named.items():
        if word not in table and word not in IGNORED:
            table[word] = emojis[:LIMIT]
    with open(args.out, "w", encoding="utf8", newline="\n") as out:
        for word, emojis in table.items():
            out.write(f"{word}\t{' '.join(emojis)}\n")
    print(len(table), "words")


if __name__ == "__main__":
    main()
