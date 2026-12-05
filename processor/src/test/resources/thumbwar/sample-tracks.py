"""Generates the hand-authored sample-tracks.csv fixture (guide.md 3.1).

Not a tracker: every position here is authored by hand to tell a specific
story, so the frontend has something in the real format to render before the
processor exists. Deterministic -- fixed seed, same bytes every run.
"""
import os
import random

FPS = 30000 / 1001.0
END = 9.976
PIN_LINE = 145
LEAD_MARGIN = 12

rng = random.Random(334)


def j(amount):
    return rng.uniform(-amount, amount)


def lerp(a, b, t):
    t = max(0.0, min(1.0, t))
    return a + (b - a) * t


_lead = "NEUTRAL"


def lead_state(p1y, p2y):
    """Hysteresis: a lead must open by leadMargin to be declared, and holds
    until it collapses to half that. Without the second half, a near-tie
    flickers between NEUTRAL and LEADING frame by frame."""
    global _lead
    gap = p1y - p2y          # positive means P2 is higher, so P2 leads
    release = LEAD_MARGIN / 2.0
    if gap > LEAD_MARGIN:
        _lead = "P2_LEADING"
    elif -gap > LEAD_MARGIN:
        _lead = "P1_LEADING"
    elif (_lead == "P2_LEADING" and gap < release) or \
         (_lead == "P1_LEADING" and -gap < release):
        _lead = "NEUTRAL"
    return _lead


def phase(t):
    """Return (p1x, p1y, p2x, p2y, p1src, p2src, state) for time t."""
    # --- 0.0-1.4  thumbs up and level, hands not yet closed: NEUTRAL
    if t < 1.4:
        p1y, p2y = 91 + j(3), 89 + j(3)
        return (300 + j(2), p1y, 328 + j(2), p2y,
                "SPLIT", "SPLIT", lead_state(p1y, p2y))
    # --- 1.4-2.4  P1 rises, P2 forced down: the lead opens past leadMargin
    if t < 2.4:
        k = (t - 1.4) / 1.0
        p1y, p2y = lerp(91, 82, k) + j(2), lerp(89, 136, k) + j(2)
        return (lerp(300, 306, k) + j(2), p1y, lerp(328, 320, k) + j(2), p2y,
                "SPLIT", "SPLIT", lead_state(p1y, p2y))
    # --- 2.4-2.6  hands close, one blob, P2 crosses the pin line
    if t < 2.6:
        k = (t - 2.4) / 0.2
        p1y, p2y = lerp(82, 127, k) + j(2), lerp(136, 151, k) + j(2)
        return (lerp(306, 309, k) + j(1), p1y, lerp(320, 318, k) + j(1), p2y,
                "MERGED", "MERGED", lead_state(p1y, p2y))
    # --- 2.6-3.1  P1_PINNING, but only holds 0.5s -- short of pinHold
    if t < 3.1:
        return (309 + j(1), 128 + j(2), 318 + j(1), 153 + j(3),
                "MERGED", "MERGED", "P1_PINNING")
    # --- 3.1-3.6  P2 escapes: back above the line, tips separate again.
    #     P1 keeps the lead on the way out, then the gap closes to a tie.
    if t < 3.6:
        k = (t - 3.1) / 0.5
        p1y, p2y = lerp(128, 98, k) + j(2), lerp(153, 95, k) + j(3)
        src = "MERGED" if t < 3.35 else "SPLIT"
        return (lerp(309, 302, k) + j(2), p1y, lerp(318, 325, k) + j(2), p2y,
                src, src, lead_state(p1y, p2y))
    # --- 3.6-4.4  scramble: near-tie jitter that stays inside leadMargin
    if t < 4.4:
        p1y, p2y = 96 + j(4), 94 + j(4)
        return (302 + j(4), p1y, 325 + j(4), p2y,
                "SPLIT", "SPLIT", lead_state(p1y, p2y))
    # --- 4.4-5.0  P2 takes it
    if t < 5.0:
        k = (t - 3.6) / 1.4
        p1y, p2y = lerp(96, 124, k) + j(2), lerp(94, 85, k) + j(2)
        return (lerp(302, 308, k) + j(2), p1y, lerp(325, 316, k) + j(2), p2y,
                "SPLIT", "SPLIT", lead_state(p1y, p2y))
    # --- 5.0-5.2  merge, P1 driven below the pin line
    if t < 5.2:
        k = (t - 5.0) / 0.2
        p1y, p2y = lerp(124, 152, k) + j(2), lerp(85, 128, k) + j(2)
        return (lerp(308, 311, k) + j(1), p1y, lerp(316, 313, k) + j(1), p2y,
                "MERGED", "MERGED", lead_state(p1y, p2y))
    # --- 5.2-8.2  P2_PINNING, held the full 3.0s
    if t < 8.2:
        p1src = "MERGED"
        # mask breaks down for 4 frames: velocity prediction fills in
        if 6.00 <= t < 6.11:
            p1src = "PREDICTED"
        # then the pinned tip is covered entirely for 2 frames
        if 6.90 <= t < 6.97:
            return (-1, -1, 313 + j(1), 129 + j(2),
                    "MISSING", "MERGED", "P2_PINNING")
        return (311 + j(1), 153 + j(3), 313 + j(1), 129 + j(2),
                p1src, "MERGED", "P2_PINNING")
    # --- 8.2-end  pinHold satisfied
    return (311 + j(1), 153 + j(3), 313 + j(1), 129 + j(2),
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
