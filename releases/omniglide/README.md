---
license: mit
language:
- pt
- en
library_name: pytorch
tags:
- swipe
- gesture
- keyboard
- on-device
- android
datasets:
- futo-org/swipe.futo.org
---

# Omniglide

**Omniglide** turns a finger swipe over a keyboard into the word you meant. It runs fully offline, takes 2 MB, and is the swipe model of the Morrow keyboard for Android. It is made for people who write in Portuguese and English, often in the same conversation.

## What is new

- Trained from scratch on about one million real swipes, instead of a small sample.
- 387 thousand swipes of Portuguese words, built by joining pieces of those real swipes. Speed, turns and sloppiness come from real fingers.
- Better in both languages than the previous version.

## Results

Share of swipes where the first suggestion is the right word. Both versions use the same word lists and the same ranking by sentence, so only the model changes.

| Test | Previous | This version |
| --- | --- | --- |
| English sentences, real swipes | 87.8% | **89.9%** |
| Portuguese, joined from real swipes | 92.5% | **96.0%** |
| Portuguese, simulated, set 1 | 85.5% | **87.2%** |
| Portuguese, simulated, set 2 | 84.8% | **86.1%** |

The people behind the first two tests were not used in training.

**Limits.** We found no public set of real Portuguese swipes to test with, so the Portuguese numbers come from joined and simulated swipes. The joined test is built the same way as part of the training data, which favors this version. Expect lower numbers in daily use. The model file alone does not include word lists: results depend on the list and on the ranking used with it.

## Model

`swipe_model.bin` uses the OpenSwipe network: 528,802 parameters, trained with CTC. It reads the finger path as position and time, together with the position of every key, and gives the chance of each key along the path. A search over a word list then picks the word.

## Training data

| Source | Swipes | License |
| --- | --- | --- |
| [FUTO swipe dataset](https://huggingface.co/datasets/futo-org/swipe.futo.org), English | about 1,000,000 | MIT |
| FUTO swipe dataset, other layouts and French, German and Polish | about 45,000 | MIT |
| Portuguese words joined from pieces of the FUTO swipes | 386,857 | derived from the above |

## Usage

```bash
hf download gtihq/omniglide swipe_model.bin --local-dir .
```

Load the file with the OpenSwipe engine and give it a word list with frequencies.

## License and credits

MIT. The FUTO dataset license is in `LICENSE-FUTO`.

- FUTO and everyone who donated swipes to the dataset
- [OpenSwipe](https://github.com/itsdestin/openswipe) by Destin Moss, network and engine (MIT)
