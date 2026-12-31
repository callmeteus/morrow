"""Train the swipe decoder on every real swipe we have, with all the data kept on the GPU.

python train_big.py --train NAME:LAYOUT.tsv[:REPEAT] ... --val NAME:LAYOUT.tsv ... --out DIR

NAME is a prefix made by prep_big.py (data/big/NAME.*.npz). Same network and same file format as the
train.py next to this file, so the keyboard loads the result without any change. The differences are speed
(features and augmentation are computed on the GPU, so an epoch over a million swipes takes seconds, not minutes) and a
running average of the weights, which is what gets saved.
"""
import argparse
import copy
import glob
import math
import os
import sys
import time

import numpy as np
import torch
import torch.nn.functional as F

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import swipelib as S  # noqa: E402


class Swipes:
    """Swipes of one or more prefixes, each with its own layout."""

    def __init__(self, specs, root, device):
        layouts, path, aspect, labels, lens, src, index = [], [], [], [], [], [], []
        total = 0
        for i, spec in enumerate(specs):
            name, layout, *rest = spec.split("@")
            layouts.append(S.Layout(layout))
            n = 0
            for p in sorted(glob.glob(f"{root}/{name}.*.npz")):
                z = np.load(p)
                path.append(torch.from_numpy(z["path"]))
                aspect.append(torch.from_numpy(z["aspect"]))
                labels.append(torch.from_numpy(z["labels"]))
                lens.append(torch.from_numpy(z["lens"]))
                n += len(z["lens"])
            if not n:
                raise SystemExit(f"no data for {name}")
            src.append(torch.full((n,), i, dtype=torch.long))
            index += [torch.arange(total, total + n)] * (int(rest[0]) if rest else 1)
            total += n
        self.path = torch.cat(path).to(device)
        self.aspect = torch.cat(aspect).to(device)
        self.labels = torch.cat(labels).to(device).long()
        self.lens = torch.cat(lens).to(device).long()
        self.src = torch.cat(src).to(device)
        self.index = torch.cat(index).to(device)
        kmax = max(len(l.labels) for l in layouts)
        self.unit = torch.tensor([l.unit for l in layouts], device=device, dtype=torch.float32)
        geom = np.zeros((len(layouts), kmax, 4), np.float32)
        geom[:, :, :2] = -100
        mask = np.zeros((len(layouts), kmax), bool)
        for i, l in enumerate(layouts):
            geom[i, :len(l.geom)] = l.geom
            mask[i, :len(l.geom)] = True
        self.geom, self.mask = torch.from_numpy(geom).to(device), torch.from_numpy(mask).to(device)

    def batch(self, idx, aug):
        """Network input for the given swipes. `aug` redraws each one as another person on another board."""
        p, asp, src = self.path[idx], self.aspect[idx], self.src[idx]
        pos, dt = p[:, :, :2].clone(), p[:, :, 2]
        u = self.unit[src]
        g, mask = self.geom[src], self.mask[src]
        height = (u * asp)[:, None]
        keys = torch.stack([g[:, :, 0] * u[:, None], g[:, :, 1] * height, 2 * g[:, :, 2] * u[:, None],
                            2 * g[:, :, 3] * height], -1)
        if aug:
            b, dev = len(idx), pos.device
            pos = pos + torch.randn(b, 1, 2, device=dev) * 0.2
            # Rows slide sideways and the board changes height; finger and keys move together.
            rows = torch.randn(b, 3, device=dev) * 0.25
            sy = torch.exp((torch.randn(b, 1, device=dev) * 0.15).clamp(-0.4, 0.4))

            def shift(y):
                r = (y / height * 3 - 0.5).clamp(0, 2)
                lo = r.floor().long().clamp(0, 1)
                f = r - lo
                return rows.gather(1, lo) * (1 - f) + rows.gather(1, lo + 1) * f

            pos = torch.stack([pos[:, :, 0] + shift(pos[:, :, 1]), pos[:, :, 1] * sy], -1)
            keys = torch.stack([keys[:, :, 0] + shift(keys[:, :, 1]), keys[:, :, 1] * sy, keys[:, :, 2],
                                keys[:, :, 3] * sy], -1)
            height = height * sy
            dt = dt * torch.exp(torch.randn(b, 1, device=dev) * 0.1) * torch.exp(torch.randn_like(dt) * 0.033)
        d = torch.diff(pos, dim=1, prepend=pos[:, :1])
        step = d.norm(dim=-1)
        total = step.sum(1, keepdim=True)
        ramp = torch.linspace(0, 1, pos.shape[1], device=pos.device).expand(len(idx), -1)
        feats = torch.stack([pos[:, :, 0] / u[:, None], pos[:, :, 1] / height, d[:, :, 0], d[:, :, 1],
                             torch.log1p(dt) / 4, step.cumsum(1) / total.clamp(min=1e-6) if aug else ramp, step / 2,
                             (torch.log1p(total) / 3).expand_as(step)], -1)
        return feats, pos, keys, mask, self.labels[idx], self.lens[idx]


def ctc(lp, labels, lens):
    steps = torch.full((len(lens),), lp.shape[1], dtype=torch.long, device=lp.device)
    return F.ctc_loss(lp.transpose(0, 1).float(), (labels + 1).clamp(min=0), steps, lens, blank=0, reduction="none",
                      zero_infinity=True)


@torch.no_grad()
def evaluate(net, data, batch=4096):
    """Mean loss and share of swipes whose best key sequence is exactly the word's."""
    net.eval()
    loss, right = 0.0, 0
    for idx in data.index.split(batch):
        feats, pos, keys, mask, labels, lens = data.batch(idx, False)
        lp = net(feats, pos, keys, mask)
        loss += ctc(lp, labels, lens).sum().item()
        best = lp.argmax(-1)
        keep = (best != 0) & (best != F.pad(best, (1, 0))[:, :-1])
        n = keep.sum(1)
        order = torch.argsort((~keep).int(), dim=1, stable=True)
        got = torch.gather(best, 1, order)[:, :labels.shape[1]] - 1
        at = torch.arange(labels.shape[1], device=lp.device)[None] < lens[:, None]
        right += ((n == lens) & ((got == labels) | ~at).all(1)).sum().item()
    return loss / len(data.index), right / len(data.index)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--train", nargs="+", required=True, help="NAME@LAYOUT.tsv[@REPEAT]")
    ap.add_argument("--val", nargs="+", required=True)
    ap.add_argument("--root", default="data/big")
    ap.add_argument("--out", required=True)
    ap.add_argument("--epochs", type=int, default=15)
    ap.add_argument("--batch", type=int, default=1024)
    ap.add_argument("--lr", type=float, default=3e-3)
    ap.add_argument("--dropout", type=float, default=0.05)
    ap.add_argument("--conv", default="96,96")
    ap.add_argument("--hidden", type=int, default=128)
    ap.add_argument("--limit", type=int, default=0, help="swipes per epoch, for a quick look")
    a = ap.parse_args()
    os.makedirs(a.out, exist_ok=True)
    torch.manual_seed(3)
    train = Swipes(a.train, a.root, "cuda")
    vals = [Swipes([v], a.root, "cuda") for v in a.val]
    net = S.build_net(dict(conv=[int(c) for c in a.conv.split(",")], hidden=a.hidden, layers=2, pointer=32),
                      a.dropout).cuda()
    average = copy.deepcopy(net)
    n = a.limit or len(train.index)
    total = a.epochs * math.ceil(n / a.batch)
    opt = torch.optim.AdamW(net.parameters(), lr=a.lr, weight_decay=1e-2)
    sched = torch.optim.lr_scheduler.OneCycleLR(opt, max_lr=a.lr, total_steps=total, pct_start=0.1)
    log = open(f"{a.out}/log.txt", "a", encoding="utf-8")

    def say(text):
        print(text, flush=True)
        log.write(text + "\n")
        log.flush()

    say(f"{vars(a)}\nparams {sum(p.numel() for p in net.parameters())} train {len(train.index)}")
    done = 0
    for epoch in range(a.epochs):
        net.train()
        t0, seen = time.time(), 0.0
        for at in torch.randperm(len(train.index), device="cuda")[:n].split(a.batch):
            feats, pos, keys, mask, labels, lens = train.batch(train.index[at], True)
            with torch.autocast("cuda", dtype=torch.bfloat16):
                lp = net(feats, pos, keys, mask)
            loss = (ctc(lp, labels, lens) / lens).mean()
            opt.zero_grad(set_to_none=True)
            loss.backward()
            torch.nn.utils.clip_grad_norm_(net.parameters(), 5.0)
            opt.step()
            sched.step()
            done += 1
            decay = min(0.999, done / (done + 10))
            with torch.no_grad():
                torch._foreach_lerp_(list(average.parameters()), list(net.parameters()), 1 - decay)
            seen += loss.detach()
        scores = " ".join(f"[{l:.3f} {100 * r:.1f}%]" for l, r in (evaluate(average, v) for v in vals))
        say(f"epoch {epoch + 1}/{a.epochs} train {float(seen) / math.ceil(n / a.batch):.4f} val {scores} "
            f"({time.time() - t0:.0f}s)")
        torch.save({"cfg": net.cfg, "state": average.state_dict()}, f"{a.out}/model.pt")
        S.export_model(average, f"{a.out}/model.bin")


if __name__ == "__main__":
    main()
