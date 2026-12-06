"""Generates the hand-authored sample-tracks.csv fixture (guide.md 3.1).

Not a tracker: every *position* here is authored by hand to tell a specific
story, so the frontend has something in the real format to render before the
processor exists. Deterministic -- fixed seed, same bytes every run.

The `state` column is **not** authored. It is derived from the positions by the
state machine in `notes/goals.md` section 2d, implemented here independently of
the Java `ThumbWarReferee`. Hand-asserting the states is how this file first
drifted out of agreement with the referee: a label can be written down a frame
before the positions it is supposed to describe actually move. Deriving it means
the fixture is consistent with the spec by construction, and any disagreement
with the referee is a real disagreement about the rules.
"""
import os
import random

FPS = 30000 / 1001.0
END = 9.976

# The parameter values this fixture is consistent with. These are NOT tuned
# values -- section 5 of guide.md gets those in wave 4 from real footage.
#
# PIN_LINE has to thread a needle. The spec's pin test is that BOTH tips are
# below the line, and in a pin the pinning thumb sits on top of the pinned one,
# so the line must be above the *pinner's* tip -- here y ~= 128 -- while
# staying below the thumbs' height in open play, y ~= 90-96. 125 clears the
# pinner by 3px and open play by 29px. A line placed in the gap between the two
# tips, which reads naturally but is wrong, makes a pin impossible to declare.
PIN_LINE = 125
PIN_DISTANCE = 40
PIN_HOLD = 3.0
LEAD_MARGIN = 12
MISSING_TOLERANCE = 0.25

rng = random.Random(334)


def j(amount):
    return rng.uniform(-amount, amount)


def lerp(a, b, t):
    t = max(0.0, min(1.0, t))
    return a + (b - a) * t


def phase(t):
    """Return (p1x, p1y, p2x, p2y, p1src, p2src) for time t. Positions only.

    The y values are drawn before the x values, and that order is load-bearing:
    `rng` is a single stream, so reordering the `j()` calls repositions every
    point in the file. Keep the two-step form below when editing.
    """
    # --- 0.0-1.4  thumbs up and level, hands not yet closed
    if t < 1.4:
        p1y, p2y = 91 + j(3), 89 + j(3)
        return (300 + j(2), p1y, 328 + j(2), p2y, "SPLIT", "SPLIT")
    # --- 1.4-2.4  P1 rises, P2 forced down: the lead opens past leadMargin
    if t < 2.4:
        k = (t - 1.4) / 1.0
        p1y, p2y = lerp(91, 82, k) + j(2), lerp(89, 136, k) + j(2)
        return (lerp(300, 306, k) + j(2), p1y,
                lerp(328, 320, k) + j(2), p2y, "SPLIT", "SPLIT")
    # --- 2.4-2.6  hands close into one blob, both tips driven below the line
    if t < 2.6:
        k = (t - 2.4) / 0.2
        p1y, p2y = lerp(82, 127, k) + j(2), lerp(136, 151, k) + j(2)
        return (lerp(306, 309, k) + j(1), p1y,
                lerp(320, 318, k) + j(1), p2y, "MERGED", "MERGED")
    # --- 2.6-3.1  P1 has P2 pinned, but will not hold it for pinHold
    if t < 3.1:
        return (309 + j(1), 128 + j(2), 318 + j(1), 153 + j(3),
                "MERGED", "MERGED")
    # --- 3.1-3.6  P2 escapes: the pair rises back above the line and the tips
    #     separate. P1 keeps the lead on the way out, then the gap closes.
    if t < 3.6:
        k = (t - 3.1) / 0.5
        p1y, p2y = lerp(128, 98, k) + j(2), lerp(153, 95, k) + j(3)
        src = "MERGED" if t < 3.35 else "SPLIT"
        return (lerp(309, 302, k) + j(2), p1y,
                lerp(318, 325, k) + j(2), p2y, src, src)
    # --- 3.6-4.4  scramble: near-tie jitter that stays inside leadMargin
    if t < 4.4:
        p1y, p2y = 96 + j(4), 94 + j(4)
        return (302 + j(4), p1y, 325 + j(4), p2y, "SPLIT", "SPLIT")
    # --- 4.4-5.0  P2 takes it
    if t < 5.0:
        k = (t - 3.6) / 1.4
        p1y, p2y = lerp(96, 124, k) + j(2), lerp(94, 85, k) + j(2)
        return (lerp(302, 308, k) + j(2), p1y,
                lerp(325, 316, k) + j(2), p2y, "SPLIT", "SPLIT")
    # --- 5.0-5.2  merge, P1 driven below the line in its turn
    if t < 5.2:
        k = (t - 5.0) / 0.2
        p1y, p2y = lerp(124, 152, k) + j(2), lerp(85, 128, k) + j(2)
        return (lerp(308, 311, k) + j(1), p1y,
                lerp(316, 313, k) + j(1), p2y, "MERGED", "MERGED")
    # --- 5.2-end  P2 holds the pin past pinHold and wins
    if t < 8.2:
        p1src = "MERGED"
        # mask breaks down for 4 frames: velocity prediction fills in
        if 6.00 <= t < 6.11:
            p1src = "PREDICTED"
        # then the pinned tip is covered entirely for 2 frames
        if 6.90 <= t < 6.97:
            return (-1, -1, 313 + j(1), 129 + j(2), "MISSING", "MERGED")
        return (311 + j(1), 153 + j(3), 313 + j(1), 129 + j(2), p1src, "MERGED")
    return (311 + j(1), 153 + j(3), 313 + j(1), 129 + j(2), "MERGED", "MERGED")


class Referee:
    """notes/goals.md 2d, over the authored positions.

    Written from the spec, not from ThumbWarReferee.java -- the point is for the
    two to be independent readings of the same rules, so that agreement means
    something. y grows downward, so the leading thumb has the smaller y.
    """

    def __init__(self):
        self.lead = None        # "P1" | "P2" | None
        self.pinner = None
        self.winner = None
        self.pin_start = None
        self.last = {1: None, 2: None}
        self.missing_since = {1: None, 2: None}
        self.frozen_since = None
        self.state = "NEUTRAL"

    def _resolve(self, which, point, t):
        """The last known position, or None once missing past the tolerance."""
        if point is not None:
            self.last[which] = point
            self.missing_since[which] = None
            return point
        if self.missing_since[which] is None:
            self.missing_since[which] = t
        if self.last[which] is None:
            return None
        return self.last[which] if t - self.missing_since[which] <= MISSING_TOLERANCE else None

    def judge(self, t, p1, p2):
        if self.winner is not None:
            return self.state                      # terminal

        a = self._resolve(1, p1, t)
        b = self._resolve(2, p2, t)
        if a is None or b is None:
            # Missing past the tolerance: hold the state, freeze the timers.
            if self.frozen_since is None:
                self.frozen_since = t
            return self.state
        if self.frozen_since is not None:
            if self.pinner is not None:
                self.pin_start += t - self.frozen_since
            self.frozen_since = None

        self._update_lead(b[1] - a[1])             # positive: P1 is higher

        below = a[1] > PIN_LINE and b[1] > PIN_LINE
        close = ((a[0] - b[0]) ** 2 + (a[1] - b[1]) ** 2) ** 0.5 <= PIN_DISTANCE

        if self.pinner is not None and not (below and close and self.lead == self.pinner):
            self.pinner = None                     # pin broken, timer resets
        if self.pinner is None and self.lead is not None and below and close:
            self.pinner = self.lead
            self.pin_start = t
        if self.pinner is not None and t - self.pin_start >= PIN_HOLD:
            self.winner = self.pinner

        self.state = self._state_now()
        return self.state

    def _update_lead(self, d):
        """Opens at LEAD_MARGIN, holds until the gap falls below half of it.
        Without that second threshold a near-tie flickers frame by frame."""
        release = LEAD_MARGIN / 2.0
        if d >= LEAD_MARGIN:
            self.lead = "P1"
        elif d <= -LEAD_MARGIN:
            self.lead = "P2"
        elif (self.lead == "P1" and d < release) or (self.lead == "P2" and -d < release):
            self.lead = None

    def _state_now(self):
        if self.winner:
            return self.winner + "_WINS"
        if self.pinner:
            return self.pinner + "_PINNING"
        if self.lead:
            return self.lead + "_LEADING"
        return "NEUTRAL"


rows = ["seconds,p1x,p1y,p1src,p2x,p2y,p2src,state"]
referee = Referee()
n = 0
while True:
    t = n / FPS
    if t > END:
        break
    p1x, p1y, p2x, p2y, p1src, p2src = phase(t)
    p1x, p1y, p2x, p2y = round(p1x), round(p1y), round(p2x), round(p2y)
    state = referee.judge(t,
                          None if p1src == "MISSING" else (p1x, p1y),
                          None if p2src == "MISSING" else (p2x, p2y))
    rows.append("%.3f,%d,%d,%s,%d,%d,%s,%s" % (
        t, p1x, p1y, p1src, p2x, p2y, p2src, state))
    n += 1

out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "sample-tracks.csv")
with open(out, "w") as f:
    f.write("\n".join(rows) + "\n")
print("wrote %d data rows to %s" % (len(rows) - 1, out))
