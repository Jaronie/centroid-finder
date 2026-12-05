# `sample-tracks.csv` — the wave 0 sample CSV

A hand-authored track file in the frozen format from `guide.md` section 3.1.
**Nothing here was produced by a tracker.** Every position is written by hand to
tell one specific story, so the UI and the referee can be built and rendered
before the processor emits a real CSV. Treat it as a drawing of plausible
output, not as ground truth about any clip.

Regenerate with `python3 sample-tracks.py` (fixed seed, byte-identical output).
Edit the script, not the CSV, so the file stays internally consistent.

## Shape

299 rows, one per frame, 29.97 fps, `0.000` to `9.943` seconds. Timestamps are
`%.3f` in `Locale.ROOT`, matching what `CentroidCsvWriter` already writes.
Coordinates are **full-frame**, sized to `data/videos/thumb-war.mp4` (568x320):
a side view with P1's arm entering from the left and P2's from the right, the
clasp centered near x=310, raised thumbs around y=90, and clasped thumbs in a
pin around y=128 (pinner) and y=152 (pinned). Those bands were measured off the
real pin late in that clip, not off its opening: the first ~24 seconds are the
two of them getting set and demonstrating, with no contest in it.

**The timeline here is compressed on purpose.** The clip spends most of its
length doing nothing; this fixture spends ten seconds doing everything, so there
is something to render on every row.

Header, then `seconds,p1x,p1y,p1src,p2x,p2y,p2src,state`.

## The story it tells

| Time | What happens | What it exercises |
|---|---|---|
| 0.000–1.60 | Level, thumbs apart | `NEUTRAL`, both `SPLIT` |
| 1.64–2.57 | P1 rises, P2 driven down | `P1_LEADING`, a lead opening past `leadMargin` |
| 2.40 | Hands close, one blob | `SPLIT` to `MERGED` transition |
| 2.60–3.07 | P1 pins, holds 0.50s | `P1_PINNING` **broken short of `pinHold`** |
| 3.10–3.47 | P2 climbs out, P1 still ahead | pin release that is not yet a tie |
| 3.50–4.37 | Scramble | near-tie jitter that must *not* flip the leader |
| 4.40–5.17 | P2 takes the lead, hands merge | `P2_LEADING` |
| 5.21–8.18 | P2 pins, holds 3.003s | `P2_PINNING` sustained past `pinHold` |
| 6.01–6.11 | 4 frames of mask breakdown | `PREDICTED`, mid-pin |
| 6.91–6.94 | 2 frames, pinned tip covered | `MISSING` with `-1,-1`, inside `missingTolerance` — the state must not reset |
| 8.21–end | Verdict | `P2_WINS`, held to the last row |

The two interesting rows for a renderer are the `PREDICTED` stretch and the
`MISSING` pair: a plot that draws them the same as `MERGED` is hiding exactly
the information the `src` columns exist to carry.

## Parameters it assumes

These are the values the authored states are consistent with. They are **not**
the tuned values — section 5 of `guide.md` gets those in wave 4 from real
footage. If you change them in the referee, this fixture's `state` column stops
agreeing with it.

| Parameter | Value here |
|---|---|
| `pinLine` | y = 145 |
| `pinHold` | 3.0 s |
| `pinDistance` | 40 px |
| `leadMargin` | 12 px, released at 6 px |
| `missingTolerance` | > 0.07 s (the gap at 6.91 must be tolerated) |

`leadMargin` is applied with hysteresis: a lead has to open by 12 px to be
declared, and then holds until the gap collapses below 6 px. Without that second
threshold a near-tie flickers between `NEUTRAL` and `*_LEADING` frame by frame,
which is why the `LEADING` labels in this file are derived from the gap rather
than asserted by hand — the positions are authored, the lead states follow from
them.

y grows downward: the winning thumb has the **smaller** y.
