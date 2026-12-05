"""Generates the hand-authored sample-tracks.csv fixture (guide.md 3.1).

Not a tracker: every position here is authored by hand to tell a specific
story, so the frontend has something in the real format to render before the
processor exists. Deterministic -- fixed seed, same bytes every run.
"""
import os
import random

FPS = 30000 / 1001.0
END = 9.976
PIN_LINE = 150

rng = random.Random(334)


def j(amount):
    return rng.uniform(-amount, amount)


def lerp(a, b, t):
    t = max(0.0, min(1.0, t))
    return a + (b - a) * t


def phase(t):
    """Return (p1x, p1y, p2x, p2y, p1src, p2src, state) for time t."""
    # --- 0.0-1.4  both thumbs up, level, separate: NEUTRAL
    if t < 1.4:
        return (283 + j(2), 101 + j(3), 327 + j(2), 103 + j(3),
                "SPLIT", "SPLIT", "NEUTRAL")
    # --- 1.4-2.4  P1 rises, P2 forced down: P1_LEADING
    if t < 2.4:
        k = (t - 1.4) / 1.0
        return (lerp(283, 296, k) + j(2), lerp(101, 89, k) + j(2),
                lerp(327, 318, k) + j(2), lerp(103, 141, k) + j(2),
                "SPLIT", "SPLIT", "P1_LEADING")
    # --- 2.4-2.6  hands close up, blob merges, P2 crosses the pin line
    if t < 2.6:
        k = (t - 2.4) / 0.2
        return (lerp(296, 303, k) + j(1), lerp(89, 94, k) + j(1),
                lerp(318, 312, k) + j(1), lerp(141, 157, k) + j(2),
                "MERGED", "MERGED", "P1_LEADING")
    # --- 2.6-3.1  P1_PINNING, but only holds 0.5s -- short of pinHold
    if t < 3.1:
        return (303 + j(1), 95 + j(2), 312 + j(1), 160 + j(3),
                "MERGED", "MERGED", "P1_PINNING")
    # --- 3.1-3.6  P2 escapes: back above the line, tips separate again
    if t < 3.6:
        k = (t - 3.1) / 0.5
        return (lerp(303, 291, k) + j(2), lerp(95, 108, k) + j(2),
                lerp(312, 322, k) + j(2), lerp(160, 112, k) + j(3),
                "MERGED" if t < 3.35 else "SPLIT",
                "MERGED" if t < 3.35 else "SPLIT",
                "NEUTRAL")
    # --- 3.6-4.4  scramble, near-tie jitter around leadMargin
    if t < 4.4:
        return (291 + j(4), 105 + j(6), 322 + j(4), 104 + j(6),
                "SPLIT", "SPLIT", "NEUTRAL")
    # --- 4.4-5.0  P2 takes it
    if t < 5.0:
        k = (t - 3.6) / 1.4
        return (lerp(291, 299, k) + j(2), lerp(105, 131, k) + j(2),
                lerp(322, 311, k) + j(2), lerp(104, 90, k) + j(2),
                "SPLIT", "SPLIT", "P2_LEADING")
    # --- 5.0-5.2  merge, P1 driven below the pin line
    if t < 5.2:
        k = (t - 5.0) / 0.2
        return (lerp(299, 304, k) + j(1), lerp(131, 158, k) + j(2),
                lerp(311, 307, k) + j(1), lerp(90, 93, k) + j(1),
                "MERGED", "MERGED", "P2_LEADING")
    # --- 5.2-8.2  P2_PINNING, held the full 3.0s
    if t < 8.2:
        p1src = "MERGED"
        # mask breaks down for 3 frames: velocity prediction fills in
        if 6.00 <= t < 6.11:
            p1src = "PREDICTED"
        # then the pinned tip is covered entirely for 2 frames
        if 6.90 <= t < 6.97:
            return (-1, -1, 307 + j(1), 93 + j(2),
                    "MISSING", "MERGED", "P2_PINNING")
        return (304 + j(1), 163 + j(3), 307 + j(1), 93 + j(2),
                p1src, "MERGED", "P2_PINNING")
    # --- 8.2-end  pinHold satisfied
    return (304 + j(1), 163 + j(3), 307 + j(1), 93 + j(2),
            "MERGED", "MERGED", "P2_WINS")


rows = ["seconds,p1x,p1y,p1src,p2x,p2y,p2src,state"]
n = 0
while True:
    t = n / FPS
    if t > END:
        break
    p1x, p1y, p2x, p2y, p1src, p2src, state = phase(t)
    rows.append("%.3f,%d,%d,%s,%d,%d,%s,%s" % (
        t, round(p1x), round(p1y), p1src, round(p2x), round(p2y), p2src, state))
    n += 1

out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "sample-tracks.csv")
with open(out, "w") as f:
    f.write("\n".join(rows) + "\n")
print("wrote %d data rows to %s" % (len(rows) - 1, out))
