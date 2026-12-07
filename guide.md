# Thumb Wars — Implementation Guide

The agreed plan: what we decided, who owns what, and what has to be true before
each piece can start. `notes/goals.md` holds the original goal list and the long-form
step-by-step. `context.md` is the codebase tour, written for an LLM.

## At a glance

We do not both own everything. The split is by module, and neither of us edits
the other's files.

**Seadrah owns `processor/`** — everything that turns pixels into positions:
the binary mask, geodesic tip finding, the tracker, the `ThumbWarApp` CLI. Also
`JobRunner`, which lives in `server/` but exists only to build the CLI command.

**Jaron owns the server, the UI, and the rules of the game** — everything from
the tip positions onward: the click-to-seed flow, the sample and preview
endpoints, `ProcessController`, the track plots, and **`ThumbWarReferee`**, the
state machine that decides who is winning. The referee is a Java file in
`processor/`, but it is pure logic over `(seconds, p1, p1src, p2, p2src)` with
no dependency on the imaging code, and it pairs with the verdict display Jaron
already owns.

Rough line: Seadrah answers *where are the thumbs*, Jaron answers *who is
winning* and everything a person sees.

The seam between us is the CSV format and the CLI flags, frozen in section 3
before either side starts. That is what lets both halves be built at the same
time: Jaron can render a hand-written CSV long before the tracker produces a
real one.

Wave-by-wave steps, with each person's step and the condition for moving on, are
in section 4.

### Where it stands

| Wave | Seadrah (`processor/`) | Jaron (server, UI, rules) |
|---|---|---|
| 0 — contracts | done | footage recorded (11 clips) |
| 1 — find the tips | done | referee done; seed picker and `/sample` outstanding |
| 2 — track them | done | plots and verdict display outstanding |
| 3 — wire it up | done | `ProcessController` takes the seeds; preview endpoint and UI outstanding |
| 4 — tune | in progress: 6/8 on normal rounds | — |

**What works now:** a new tracker, the hand-split approach (2.8), gets the right
answer on 6 of the 8 normal recorded rounds. All four rounds with no winner come
out with no winner, and two of the four win rounds name the right winner.

**The CLI (`ThumbWarApp`) runs the hand-split approach.** The two `--seed`
clicks are each player's **hand**, not their thumb — see 2.8. The older
geodesic tracker from 2.1–2.7 has been deleted from the code.

**What is left:**

1. **Two win rounds** (`p2_win`, `p1_wins_p3`) still come out with no winner.
   Both have the phone moving partway through. See wave 4.
2. **More footage, on a stand.** A fixed phone removes the zoom and pan that
   hurt both of those clips, and more win rounds make it clear whether a change
   really helps.
3. **The UI.** The server now accepts the two hand clicks
   (`POST /process/{file}?...&p1Seed=X,Y&p2Seed=X,Y`, see 3.3) and runs a
   thumb-war job. The frontend still needs a screen to click the hands.

---|---|---|
| 0 — contracts | done | footage **not recorded** |
| 1 — find the tips | done | referee done; seed picker and `/sample` outstanding |
| 2 — track them | done | plots and verdict display outstanding |
| 3 — wire it up | done | preview endpoint, `ProcessController`, UI outstanding |
| 4 — tune | blocked on footage | blocked on footage |

**Built and passing end to end:** mask → geodesic tips → tracker → referee →
CSV, driven by the `ThumbWarApp` CLI and reachable through `JobRunner`. 327
processor tests, 98 server tests. A full-clip run produces a real `state`
column, and a pin verdict has been observed on `thumb-war.mp4`.

**The two things standing between here and a finished project:**

1. **Footage.** Everything left is measurement, and there is nothing to measure.
   Needed: 3–5 complete games, one torture clip, and one self-thumb-war clip
   (one person, both hands) which is the only thing that proves nothing is
   leaning on skin colour. Read 2.6 before setting up the camera — the pinned
   thumb has to stay visible or no clip can ever produce a win.
2. **The UI path.** The processor side is reachable only from the command line.
   Nothing a person clicks reaches it yet.

Most of section 5 is about the first design. The hand tracker uses only two
referee numbers from it: the 3-second pin hold and the lead margin.

---

## 1. Decisions

### No markers on the thumbs

We considered a different colored marker per thumb. We decided against props.

### The tip algorithm is implemented once, in Java

The frontend keeps a JavaScript port of the binarizer and group finder
(`src/utils/`) so it can re-binarize a frame live while sliders move. **We are
not porting the tip-finding algorithm.** Two implementations of a BFS over a
mask would have to be kept in agreement, and a parity bug there is far harder to
chase than in a per-pixel binarizer.

Live preview therefore stays mask-only — color, threshold and crop, which is
what actually needs dragging. Tips come from `GET /preview/{filename}`, which
invokes the jar's `--preview-frame` mode. One implementation of the hard part.

### Tips are found by shape, not by color

Identity does not come from color and does not come from guessing across a
merge. It comes from **each thumb being attached to its own arm**. The
requirement we are holding ourselves to: *one person must be able to thumb-war
themself and have it still work.* Two thumbs on the same body, same skin, same
lighting. Nothing color-based can separate those, so nothing load-bearing is
color-based.

Color remains available as an **optional extra cue**, enabled only when the two
sampled colors are measurably far apart. It never carries the result on its own.

---

## 2. How tracking works

> 2.1–2.7 describe the first design. Its code has been deleted; these sections
> stay because they explain why it was replaced. **2.8 is what runs now.**

### 2.1 The crop is mandatory

Skin tone matches hands, wrists, arms and anything beige behind them.
`--crop=X,Y,W,H` and `--inset=N` already exist and already map centroids back to
full-frame coordinates. Crop tightly around the clasped hands. Everything below
assumes that crop.

### 2.2 Anchors: where each arm enters the crop

With a tight crop, the skin blob runs off the edge of the crop in two places —
one arm each. Those two border-contact regions are the **anchors**. They are
stable for the whole game; the hands move, the arms' entry points barely do.

The two seed clicks (section 3.3) tell us which anchor belongs to P1 and which
to P2: each seed click is attributed to the anchor that is geodesically nearest
to it. After that the clicks are not needed again.

Anchors are recomputed every frame but expected to stay put; a sudden jump is a
signal that the crop is wrong or an arm left the frame.

### 2.3 Tips: geodesic extremities

For each anchor, BFS **through the mask** (not straight-line distance) to get the
distance-through-the-shape to every skin pixel. Each thumb's tip is the farthest
point from its own anchor.

This is what survives the merge. To reach P2's tip starting from P1's arm, a path
must cross the contact bridge between the hands and travel down P2's hand, which
is much farther than P1's own tip. So each anchor finds its own thumb even when
the two thumbs are a single connected blob.

**The tracked point is the centroid of the tip region**, not a single extreme
pixel: take every pixel within a small distance of the geodesic maximum and
average them. One pixel is noisy; the tip region is stable.

**Each anchor searches only the pixels it owns.** A pixel belongs to whichever
anchor reaches it in fewer steps. Without that restriction the paragraph above
is wrong in the most ordinary frame there is: with a tight crop *both* arms run
off the edge, so the single farthest point through the shape from P1's anchor is
the far edge of P2's arm — farther than P1's own thumb, and not a thumb at all.
The first implementation put P1's tip out on the opposite wrist. Ownership is
the same principle the design already rests on, applied per pixel: a thumb
belongs to the arm it is attached to.

### 2.4 Temporal continuity

The geodesic result is checked against the previous frame before it is accepted.
A tip that jumps farther than a thumb can move in one frame is rejected and the
predicted position (last known plus velocity) is reported instead, marked
`PREDICTED`. This catches the cases where the mask breaks down for a frame.

Speeds are in **pixels per second**, not per frame, so the same numbers hold at
any frame rate, and they are converted into the decoded frame's pixels when
`--scale` is in play. An unconverted limit at `--scale=0.5` is twice as
permissive as intended, and the rejection quietly stops rejecting.

### 2.4.1 Which tip is whose is decided here, not in 2.3

Geodesic ownership answers *where the two extremities are*. It is not reliable
for *whose they are*, and the difference matters as soon as the thumbs cross.

Ownership assigns a tip by which side of the frame it is on. Once P1's thumb
leans past the midline, P2's anchor genuinely does reach it in fewer steps, and
the two labels swap. Three things were tried against synthetic crossings before
accepting that:

- **A turn penalty** on the path, so rounding a corner at the crossing costs
  something. No effect at any penalty from 0 to 4000. The thumbs are about ten
  pixels wide, so a path turns *inside* the blob in free 45° steps and never
  pays.
- **Jump rejection** (2.4) on its own. The swap is smooth — measured per-frame
  movement through a crossing stays at 1–4 px — so there is no jump to catch.
- **Skeletonising first**, so a junction forces a sharp turn. Thinning a
  crossing produces a **Y, not an X**: the thumbs' bases are closer together
  than the thumbs are wide, so their lower halves merge into one trunk. A Y does
  not record which branch joins which hand. (Worth noting separately: on
  non-crossing scenes the skeleton was about 7× more accurate, 1 px error
  against 7 px. It is a precision idea, not a crossing fix.)

The silhouette does not contain the answer. Which thumb passes over the other is
depth, and a mask has no depth.

**So the tracker labels, and it labels by momentum.** The tip finder emits two
*unlabelled* extremities; each frame the tracker scores both pairings against
where the two thumbs were predicted to be and takes the better fit. On synthetic
crossings this holds identity at every speed tested, from 5° to 30° of rotation
per frame, and it correctly declines to swap when the thumbs approach and
retreat without crossing. Geodesic ownership is still used, but only to label
the first frame and to recover after a long `MISSING`.

**The known gap:** thumbs that park together motionless for roughly ten frames
and then separate. Velocity has decayed by then and the choice is a coin flip.
Matching on the last *significant* direction of travel, rather than the current
one, softens it but does not remove it. A long motionless dwell is a pin, and a
pin is decided by y-ordering, so this degrades into a wrong position rather than
a wrong winner — the same way 2.6 does.

### 2.5 When the blob does split

Two separate components above the minimum size is the easy case: assign each
component to whichever anchor it contains, and take the tip within each.

`SPLIT` versus `MERGED` is decided by asking whether **the two anchors are in
the same connected component**, not by counting blobs over a size threshold.
Counting says "there are two components somewhere in the crop", which a patch of
mis-thresholded background satisfies as well as a second hand: on real footage
that rule called 570 frames of plainly clasped hands `SPLIT`. Reachability
between the arms is what the column is actually claiming. The minimum size is
still used, for its other job — deciding there is no hand in the crop at all.

### 2.6 The honest limit

If the pinning thumb physically covers the pinned thumb's tip, no
silhouette-based method can find it — the pixels are not there.

The method degrades in the right direction: it returns the farthest *visible*
point of the pinned thumb, which is still on that thumb's own side and still
below the pinning thumb. The y-ordering stays correct, and the y-ordering is the
verdict. We report a slightly wrong *position* rather than a wrong *winner*.

**Measured, and the paragraph above is too optimistic.** On the clasped stretch
of `thumb-war.mp4` the two tips do not stay ordered — they collapse onto each
other, 3–5 px apart, with the y gap at 0 or 1 px for seconds at a time. There is
not a slightly wrong position; there is one visible tip being reported twice.

That propagates exactly as far as it has to and no further. With no vertical gap
there is no leader, and with no leader the referee declares no pinner, so the
run ends in `NEUTRAL`/`*_LEADING` rather than naming a wrong winner. The failure
is a refusal to call it, which is the right way for this to break.

What it means in practice: **a clip where the pinned thumb disappears from the
silhouette cannot produce a win verdict, by any amount of tuning.** The camera
has to be placed so the pinned tip stays visible — far enough side-on that the
pinning thumb does not occlude it. That is a constraint on the footage, not a
bug to fix in the code, and it is the main thing to get right while recording.

### 2.7 A pin is a shape, not a proximity

The obvious test for a pin is "the tips are close together and low", as one
distance. It does not work, and the way it fails is instructive.

Euclidean closeness cannot tell **stacked** thumbs from **side-by-side** ones.
Two thumbs pressed one on top of the other are near each other; two thumbs
standing straight up beside each other are also near each other. One is a pin
and the other is a stalemate, and a single distance reads them identically.
That is why `stalemate.MOV` could be made to declare a winner.

So the test is two separate things:

- **horizontally close** — `|p1x - p2x| <= pinDistance` — the thumbs are in
  contact;
- **vertically separated** — `|p1y - p2y| >= leadMargin` — one is on top of the
  other.

Both, plus both tips below `pinLine`, plus the thumb on top being the current
leader. The vertical test reuses `leadMargin` deliberately: the gap that counts
as a lead is exactly the gap that counts as one thumb being over another.

This also gives a pin a way to break that it did not have before. A pinned
thumb that pushes back up to level, without the hands coming apart, now ends
the pin — under a plain distance test the tips are still close and the pin
would run on to a win.

### 2.8 The hand-split approach (what the CLI runs)

Sections 2.1–2.7 describe the first design. Testing it on real footage showed
it breaks when the phone is handheld, when skin is in shadow, and when one thumb
hides the other. The hand-split approach replaced it. In plain terms:

**1. The user clicks each player's hand**, not their thumb: the middle of the
back of the hand or fist. P1 is always the left player, P2 the right.

**2. Find the skin.** A pixel is skin if its red share — red divided by
red + green + blue — is between 0.405 and 0.50. Brightness cancels out of that
ratio, so it works in shadow and for different skin tones. The beige wall sits
near 0.37 and the orange picture above 0.50. Some shadowed skin still fails
this, so a looser test fills those holes, but only by growing a few pixels out
from skin that already passed. That stops it spreading onto the wall or the
picture. (`RednessShareBinarizer`)

**3. Split the hands apart** with a "watershed". Each player's colour floods
outward from their hand click and from where their arm enters the edge of the
area (left edge for P1, right edge for P2). It spreads through easy, smooth skin
first and is slowed by edges and dark lines. The two floods meet at the crease
between the hands. Growing from the hands rather than the thumbs matters: a
thumb joins its own hand through smooth skin but only touches the other thumb
across a crease. (`WatershedSplitter`, `HandSplitFollower`)

**4. Follow the hands as they move.** Each frame, it measures how far each
hand shifted and moves that hand's click point with it.

**5. Each thumb tip** is the highest point of that player's area, close to
where the tip was last frame — a tip cannot jump across the frame in a
thirtieth of a second.

**6. Decide if it is a pin.** For each player, measure how high the thumb tip
is above their own hand, and compare it with how high it is when raised. A
thumb is "down" below 70% of its raised height (and back "up" above 80%). It is
a pin when:
- both thumbs are down — the lower tip is the one pinned; or
- one thumb is down and the other player's hand is right on top of it.

Measuring against each player's own hand means the hands can move anywhere in
the frame. A plain lead with thumbs up never counts as a pin.

**7. Who is on top** is decided over the last half second, not one frame, and
it only switches if the other player has been on top for 70% of that time. One
bad frame cannot flip it.

**8. The pinned thumb is reported as hidden** in the CSV. The referee, set to
`pinningOnlyWhenCovered`, counts a pin only from that, and a player who holds a
pin for 3 seconds wins. The CSV format did not change.

**What the user would see:** two dots on the thumb tips. While a pin is held,
the pinned player's dot disappears.

---

## 3. Frozen contracts

Neither of us changes these without telling the other. Seadrah writes to these
formats, Jaron reads them — which is what lets Jaron build the whole UI against
a hand-written CSV before any processor work lands.

### 3.1 CSV output

```
seconds,p1x,p1y,p1src,p2x,p2y,p2src,state
```

| Column | Values |
|---|---|
| `seconds` | frame timestamp, 3 decimals, as `CentroidCsvWriter` writes it |
| `p1x,p1y` / `p2x,p2y` | tip position in **full-frame** coordinates; `-1,-1` if missing |
| `p1src` / `p2src` | `SPLIT` \| `MERGED` \| `PREDICTED` \| `MISSING` |
| `state` | `NEUTRAL` \| `P1_LEADING` \| `P2_LEADING` \| `P1_PINNING` \| `P2_PINNING` \| `P1_WINS` \| `P2_WINS` |

One row per frame, so the time axis stays continuous. `-1,-1` for missing is the
existing convention — do not invent another one.

`p1src`/`p2src` say how that tip was resolved; `state` is the referee's verdict.
`MERGED` is normal and expected during a pin, not an error. The `src` columns
exist so we can tell, while tuning, whether a bad verdict came from bad tracking
or bad refereeing.

**y grows downward.** The thumb that is winning has the *smaller* y.

### 3.2 CLI

```
java -jar centroidFinder.jar <video> <hexColor> <threshold> [output.csv] \
    [--inset=N | --crop=X,Y,W,H] [--scale=F] \
    --seed=P1:X,Y --seed=P2:X,Y \
    [--start=S] [--end=E] \
    [--min-size=N] [--tip-radius=PX] \
    [--pin-line=Y] [--pin-hold=SEC] [--lead-margin=PX] [--pin-distance=PX] \
    [--color-cue=auto|off] [--preview-frame=N]
```

The four positional arguments and `--inset`/`--crop`/`--scale` already exist and
keep working unchanged. Everything from `--seed` onward is new.

**With the hand tracker (2.8):**

- The `--seed` points are the middle of each player's **hand**.
- The colour and threshold are still required but not used. Skin is found by
  its red share instead.
- `--crop`, `--inset`, `--min-size`, `--tip-radius`, `--pin-line` and
  `--pin-distance` are accepted but ignored. The app lists them on stderr.
- `--pin-hold` and `--lead-margin` are used.
- Frames are decoded at 0.7 scale at most. A smaller `--scale` is used as given.
- `--color-metric` was removed.

Seeds and distances are in **full-frame source coordinates**, like
`--crop`, so they survive a change to `--scale`.

### 3.3 HTTP

```
GET  /api/videos                       (exists)
GET  /thumbnail/{filename}             (exists)
POST /process/{filename}               (gains parameters)
GET  /process/{jobId}/status           (exists)
GET  /sample/{filename}?x=X&y=Y        (new — the RRGGBB at that pixel)
```

New `POST /process` parameters. Sending both seeds makes it a thumb-war run;
sending neither keeps the old single-colour run. The seeds are clicks on each
player's **hand**, `X,Y` in full-size video pixels, P1 on the left. Everything
else is optional:

```
p1Seed=X,Y   p2Seed=X,Y   crop=X,Y,W,H   scale=F   start=S   end=E
minSize=N    tipRadius=PX  pinLine=Y   pinHold=SEC   leadMargin=PX
pinDistance=PX   colorCue=auto|off
```

`targetColor` and `threshold` stay required. The hand tracker ignores them, so
any valid values work. Bad values are a 400 with a message (for example "p1Seed
and p2Seed must be given together."). Parsing is in `ThumbWarQuery`.

Keep `ProcessController`'s existing property that **every possible 400 is
checked before a job id is minted**. Once 202 goes out we have promised to do
the work.

---

## 4. Build order

Five waves. Each wave has one step for Seadrah and one for Jaron that can be
built at the same time, plus the condition for moving on. Do not start a wave
before the previous wave's exit condition is met — every one of them is there
because the next wave would otherwise be built on something unverified.

Ownership boundary: **Seadrah owns `processor/`, Jaron owns the server and the
UI.** Two deliberate crossings:

- **`JobRunner` belongs to Seadrah** even though it lives in `server/`. It
  builds the `java -jar` command string, so it moves in lockstep with the CLI
  flags, and the integration tests covering it are already on that side. Jaron
  owns `ProcessController`, directly above it.
- **`ThumbWarReferee` belongs to Jaron** even though it lives in `processor/`.
  It is one standalone file with no dependency on the imaging code, so it does
  not drag ownership of anything else across with it.

---

### Wave 0 — Footage and contracts

Nothing can be tuned, and nothing can be built against, until this exists.

**Together:** record the footage.
- [ ] side view, so "height" is the image's vertical axis
- [ ] both arms entering the crop from opposite sides
- [ ] 3–5 complete games
- [ ] one torture clip: fast scrambling, a hand leaving frame, a long pin,
      repeated merging and separating
- [ ] **one self-thumb-war clip** — one person, both hands. This is the clip
      that proves nothing is quietly leaning on color

**Seadrah:** freeze the contracts in section 3 and hand them over.
- [x] CSV columns, CLI flags, HTTP parameters written down and agreed —
      section 3 of this file is the frozen version
- [x] a hand-written sample CSV in the 3.1 format, so Jaron has something to
      render on day one — `processor/src/test/resources/thumbwar/sample-tracks.csv`,
      299 rows covering a broken pin, a held pin, `PREDICTED` and `MISSING`
      frames, and a `P2_WINS` verdict. Its README lists the parameter values the
      `state` column assumes; the referee has to agree with them or the fixture
      stops being a usable test input
- [x] and it is held to that: the positions are authored by hand, but the
      `state` column is **derived** from them by an independent implementation
      of the rules in `sample-tracks.py`, and
      `SampleTracksRefereeTests` asserts that `ThumbWarReferee` reproduces all
      299 states. Hand-asserted states drifted out of agreement once already —
      a label can describe a frame the positions have not reached yet

**Exit:** footage recorded, contracts agreed, sample CSV handed over.

---

### Wave 1 — Find the tips at all

The risky wave. Both halves are self-contained and neither needs the other.

**Seadrah:** tip extraction on synthetic shapes, no video involved.
- [x] `BinaryMask` — binarize + crop into an `int[][]`, carrying the offset
      needed to map back to full-frame coordinates
- [x] `GeodesicField` — BFS through the mask from a set of start pixels,
      returning a distance field. Same flood-fill machinery as
      `DfsBinaryGroupFinder`, different accumulation
- [x] `AnchorLocator` — the mask's border-contact regions, each attributed to P1
      or P2 by the seed clicks
- [x] `ThumbTipFinder` — per anchor, the centroid of the pixels within
      `tipRadius` of that anchor's geodesic maximum
- [x] Tests: two rounded-rectangle "thumbs" over a "fist" mass, drawn in code
      and moved by hand into crossed and fully overlapping positions. The
      expected tips are known exactly, so these assert positions, not ranges

**Jaron:** seeds out of the UI, and the referee's rules.
- [ ] Click two points on the thumbnail to seed P1 and P2. `FrameOverlay`'s
      `toImagePoint` already converts a pointer event to frame pixels; this adds
      two markers and the pick order
- [ ] `GET /sample/{filename}?x=X&y=Y` — the RRGGBB at that pixel, reusing the
      cached first-frame path `ThumbnailController` already has
- [x] `ThumbWarReferee` — the pure state machine from section 2 of
      `notes/goals.md`, over `(seconds, p1, p1src, p2, p2src)`. No video, no
      I/O, no dependency on the tracker, so it can be written now
- [x] Referee tests on fabricated sequences: a clean pin and win, a pin broken
      just short of `pinHold`, jittery ties around `leadMargin`, a tip missing
      mid-pin, and neither thumb ever crossing the pin line

**Exit — the design gate.** On synthetic crossed thumbs, both anchors resolve to
the correct tips at every crossing angle, including full overlap. If they do
not, the order of fixes is: tighten the crop, then skeleton-based tip
extraction, then enable the color cue, then reconsider markers. **Do not build
wave 2 on a failing gate.**

> **Outcome.** Separated, merged and pinned all pass; a symmetric X crossing
> fails, with the two tips exactly swapped. The fallback order above was worked
> through and the first two do not apply — the crop cannot separate two thumbs
> that overlap each other, and skeletonising a crossing yields a Y that has
> already lost the information. The reason is in 2.4.1: no per-frame method on
> a silhouette can resolve it. The gate was met instead by moving the labelling
> into the tracker, where momentum settles it, so wave 2 is not built on a
> failing gate — it is what fixed it. The colour cue remains available for the
> dwell case and is still barred from deciding alone.

On real footage the merged case passes: at 15s in `thumb-war.mp4` both tips land
within 6 px of hand-measured positions, in one connected blob, with the two
players' different skin tones under a single threshold.

---

### Wave 2 — Track them over time

**Seadrah:** turn per-frame tips into two time series.
- [x] `TrackedTarget` — name, anchor, last known tip, velocity, optional color
- [x] `TipTracker` — temporal continuity: velocity prediction, jump rejection,
      and the `SPLIT`/`MERGED`/`PREDICTED`/`MISSING` bookkeeping
- [x] `TopNComponentSelector` — top N groups above a minimum size, for the split
      case and for noise filtering
- [x] `MultiTargetPipeline` — iterates `Iterable<VideoFrame>` like
      `VideoPipeline`, reuses `FrameValidator`, emits two tips plus sources
- [x] `MultiCentroidCsvWriter` — the format in 3.1

**Jaron:** make two tracks and a verdict visible.
- [ ] Parse the 3.1 CSV and plot both tips' y over time
- [ ] Render `p1src`/`p2src` distinctly — a `MERGED` stretch must look different
      from a `PREDICTED` one
- [ ] Show the verdict from the referee: `P2 wins at 12.40s (pinned 3.0s)`, or
      "no winner"
- [ ] Extend the existing ROI overlay to draw the two seed markers and the pin
      line alongside the crop rectangle

**Exit — the real gate.** Run the tracker on the **self-thumb-war clip** with
`--color-cue=off` and plot it. The two tracks stay separated for the whole clip.
That is the hardest case we care about; if it holds, the approach is sound.

> **Outcome: not met, and cannot be assessed yet** — the self-thumb-war clip
> does not exist. On synthetic crossings the tracks hold identity on every
> frame. On `thumb-war.mp4` they do not: across 889 frames the two tips come
> within 5 px of each other on 130 of 820 frames with tips, almost all during
> the clasp, where the pinned tip is not in the silhouette at all. See 2.6 —
> that is a limit of the footage, not of the tracker, and this gate stays open
> until there is a clip that can test it.

---

### Wave 3 — Wire it end to end

**Seadrah:** the CLI, including a single-frame mode.
- [x] `ThumbWarApp` — CLI entry point, reusing the existing crop/scale parsing
- [x] `--preview-frame=N` — run the tracker on **one** frame and print the two
      tips as JSON on stdout, instead of writing a CSV. This is what makes live
      tuning possible without a second implementation of the algorithm
- [x] `--start` / `--end` time range
- [x] `JobRunner` — pass the new flags through

**Jaron:** the parameters, the preview endpoint, and the tests.
- [ ] `GET /preview/{filename}?p1Seed=&p2Seed=&crop=&tipRadius=&minSize=` —
      invokes the jar's `--preview-frame` mode and returns the two tips as JSON.
      Tune `tipRadius` and `minSize` against a real frame with it
- [x] `ProcessController` — accept and validate the new parameters, keeping the
      existing property that every possible 400 is checked *before* a job id is
      minted
- [ ] Expose the seeds, crop and referee parameters in the UI
- [ ] Mock-mode equivalents for `/sample` and `/preview`, so the UI still runs
      with `VITE_USE_MOCKS=true`
- [ ] Cypress coverage for the new flow: pick a video, click two seeds, drag a
      crop, submit, see a verdict

**Exit:** an end-to-end run from the UI produces a CSV with a `state` column and
a verdict, on at least one real clip.

> **Outcome: half met.** From the command line it works — a run on
> `thumb-war.mp4` writes a real `state` column with leads and a `P2_PINNING`
> stretch in it. `ThumbWarApp` builds a configured `ThumbWarReferee` from the
> 3.2 flags, and `JobRunner` passes them through, so the server can drive it.
> What is missing is the UI path: the preview endpoint, the parameters in
> `ProcessController`, and anything a person clicks. **From the UI** is still
> false.

---

### Wave 4 — Tune

**Together.** This wave is measurement, not construction.
- [x] Run every recorded game and compare the verdict against what you saw by
      eye — automated as `FootageVerdictTests`, which scores the whole library
      against `processor/src/test/resources/thumbwar/clips.tsv`
- [ ] Tune the parameters below and **write the working values into the table**
- [ ] Note any game the referee gets wrong, and why

**Exit:** the verdict matches your eyes on every recorded game, or the
exceptions are written down with a reason.

#### What the first pass found

The first run over the eleven recorded clips did not fail in the way a tuning
pass is supposed to fail. The verdicts were not slightly off; they were **not
determined by the footage at all**. Sweeping a grid of `leadMargin` ×
`pinDistance` × `pinLine` over one fixed CSV, the same clip could be made to
report `NEUTRAL`, a lead, **or** a win. `stalemate.MOV` — two thumbs held level
and apart for ten seconds — could be made to declare a winner.

Four things came out of that, all now in place:

1. **Tune against a score, not an impression.** `clips.tsv` records what each
   clip actually shows; `FootageVerdictTests` derives every parameter by one
   rule applied blind to all eleven and prints a scoreboard. A table built from
   eleven hand-picked parameter sets measures the picking.
2. **A colour metric that survives shadow** (`--color-metric=chroma`). See
   `ChromaticityColorDistance`: in RGB, shadowed skin on this footage is
   *further* from lit skin than the background wall is, so no threshold
   separates them and the masks came out with the clasp punched out.
3. **A length unit measured from the footage** (`LengthScale`). Every distance
   in the table below was picked on a 568×320 clip and the footage is
   1080×1920, so they were all about a third of what they should be.
4. **A pin is a shape, not a proximity.** See 2.7.

(2 and 3 were later dropped. The hand tracker finds skin by red share, and
scales its distances by frame width.)

**Still open, and worth knowing before tuning further:** `ThumbWarReferee` is
terminal on the first win, so a clip containing several games can only ever
report game one. `full_tw_tests.MP4` is exactly that clip. Judging it properly
needs the referee reset between games, and nothing does that yet — the CSV has
no notion of where one game ends and the next begins.

#### What the second pass found

Run with `mvn test -Dtest=FootageVerdictTests -DexcludedGroups=` in
`processor/`. It runs each clip through the real CLI. It needs the clips in `server/data/videos`. Two clips where
the players hide their thumbs (`hide`, `p3_hiding`) are marked as edge cases:
shown, but not scored. `full_tw_tests.MP4` (every game in one clip) is left out.

Result with the hand-split approach and the user's hand clicks
(`handclicks.tsv`):

| clip | expected | got |
|---|---|---|
| p1_win | P1 | P1 at 4.3s — right |
| p3_wins_p1 | P2 | P2 at 3.9s — right |
| p2_win | P2 | no winner — wrong |
| p1_wins_p3 | P1 | no winner — wrong |
| stalemate, p3_stalemate, dance, twist_separate | none | none — right |

**Things tried along the way, in order**, so nobody repeats them:

| Tried | Result |
|---|---|
| Geodesic tracker (2.3) with a colour distance | 6/10, but only by never naming a winner |
| Following a patch of the thumb's image frame to frame | drifted onto the other hand while reporting high confidence |
| Re-finding the tip each frame near the last one | the skin mask did not contain the thumbs |
| Learning the background (empty wall) | the phone was handheld, so the frames do not line up |
| Splitting from the thumb tips | the split followed wrinkles inside one thumb |
| **Splitting from the hands** | the split holds; this is the current approach |
| Pin = both tips below a fixed line | the hands move up and down the frame, so pins kept breaking |
| Pin = one thumb lower for 3s | four false wins |
| **Pin = thumbs down against their own raised height** | current |
| Tip = farthest point along the hand | jumpier than the highest point; left off |

**Why the two win rounds still fail:**

- `p2_win`: the phone moves closer partway through. The split now holds (after
  the shadow fill), but the winner presses without lowering their own thumb
  much, and the pinned thumb's highest point is its knuckle, so the pin keeps
  dropping out for a frame or two. Each drop restarts the 3-second count.
- `p1_wins_p3`: the same knuckle problem during the pin, and afterwards the
  phone pans up to the orange picture.

Holding a pin through those short drops was tried: it also held false pins
(`stalemate` reported a win), so it is off.

**Recommendation:** record more win rounds with the phone on a stand before
tuning further. Tuning against two clips risks breaking the six that pass.

#### Cleanup

The CLI was switched to the hand tracker, and everything only the old tracker
used was deleted: `MultiTargetPipeline`, `TipTracker`, `TrackedTarget`,
`ThumbTipFinder`, `ThumbTip`, `AnchorLocator`, `Anchor` (now `Player`),
`GeodesicField`, `BinaryMask`, `TopNComponentSelector`, `LengthScale`,
`ChromaticityColorDistance`, and the experiments `BackgroundSubtractor`,
`ExtremityAnchorLocator`, `ThumbPointTracker`, `ThumbPointPipeline`,
`ThumbTipFollower`, `ThumbSplitFollower` and `TestingJavaCV`. Their tests went
with them. The scoreboard is `FootageVerdictTests` again, and it still scores
6/8.

---

### Wave 5 — Stretch

Only after wave 4. Pick by what the footage showed you needed.

**Seadrah:**
- [ ] Annotated video output (`FFmpegFrameRecorder`): tips, anchors, pin line and
      state drawn per frame. Also the fastest way to debug the tracker, so it is
      worth pulling forward if wave 1 or 2 fights back
- [ ] `ColorAffinityCue` — per-pixel assignment to the nearer of the two seed
      colors, enabled only when those colors are measurably far apart. Breaks
      ties, never decides alone
- [ ] Skeleton/medial-axis tip extraction, if geodesic maxima proved unstable
- [ ] Live camera: `FFmpegFrameGrabber` on a webcam behind the same
      `Iterable<VideoFrame>` the pipeline already consumes

**Jaron:**
- [ ] File upload through the UI instead of dropping files into `data/videos`
- [ ] Live view of the referee state during a pin, with the countdown
- [ ] Time-range control in the UI, driving `--start` / `--end`

---

## 5. Parameters

> This section is about the first design. The hand tracker (2.8) uses only
> `pinHold` (3 s) and `leadMargin` (frame width / 80, at least 2 px). Its own
> sizes scale with the frame width; see `HandSplitFollower.Config.forFrame`.

The last column gets filled in during wave 4, from footage.

| Parameter | Meaning | Starting value | Value that worked |
|---|---|---|---|
| `minSize` | smallest group that counts; filters noise | 400 | |
| `tipRadius` | how much of the tip is averaged into the point | 6 | |
| `colorMetric` | `rgb` or `chroma`; see below | `rgb` | |
| `pinLine` | y **both** tips must be below for a pin; see below | per clip | |
| `pinHold` | seconds a pin must hold to win | 3.0 | |
| `pinDistance` | max **horizontal** gap between tips for a pin (2.7) | 1.0 × arm | |
| `leadMargin` | y difference before the leader changes; also the vertical gap that makes a pin a pin (2.7) | 0.15 × arm | |
| `leadRelease` | y difference below which a lead lapses back to neutral | 6 px | |
| max tip speed | px **per second** beyond which a tip is rejected (2.4) | 12 × arm | |
| `missingTolerance` | how long a tip can be absent before state stops advancing | 0.25 s | |
| `stillSpeed` | px/s below which a thumb counts as stopped, for 2.4.1 matching | 15 | |

The starting values are what the code uses when a flag is omitted. They are
**guesses**, not measurements. `ThumbWarApp` prints the set it used on stderr
for exactly this reason: a verdict is only as good as the numbers behind it.

### The distances are not in pixels any more

`leadMargin`, `pinDistance` and max tip speed were all picked on a 568×320
clip. The recorded footage is 1080×1920, where the same real movement covers
about three times as many pixels, so every one of them was roughly a third of
what it should have been — a lead opening on noise, and no jump ever rejected.

Scaling by frame size would fix that one clip and still be wrong for a camera
held closer or further away. So they are now fractions of a unit measured from
the footage: **the width of an arm where it crosses the crop border**, which
`AnchorLocator` already computes, since an anchor is exactly that run of border
pixels. See `LengthScale`.

| Parameter | Fraction of arm width |
|---|---|
| `leadMargin` | 0.15 |
| `pinDistance` | 1.0 |
| max tip speed | 12.0 per second |

`ThumbWarApp` measures it by decoding a handful of frames before the run and
taking the median — the median rather than the mean because an arm half out of
the crop for one frame gives a wild reading. A flag given explicitly still
wins, and a clip whose arms cannot be measured falls back to values that
reproduce the old 568×320 defaults.

### `--color-metric=chroma`, for uneven light

The default RGB metric treats a colour as a point in RGB space, so turning a
light down moves it a long way. Skin is the worst case. Measured on
`p1_win.MOV`:

| | RGB distance | chromaticity distance |
|---|---|---|
| lit skin | 0 | 0.00 |
| shadowed clasp | 72 | 0.68 |
| deep shadow skin | 134 | 4.47 |
| **wall, in shadow** | **56** | **8.37** |
| **wall, lit** | **76** | **9.53** |

In RGB, skin spans 0–134 while the wall sits at 56–76 — *inside* that range.
No threshold separates them, which is why those clips produced fragmented masks
with the clasp, where the thumbs are, punched out. Dividing brightness out
leaves skin at 0–4.5 and the wall at 8.4–9.5, roughly a factor of two apart,
lit and shadowed alike.

It should also help with two players under one threshold, since melanin changes
how much light skin reflects far more than it changes the proportions — which
matters because identity must never come from colour (section 1).

Where it is weak: chromaticity is a ratio, so it gets noisy as a pixel
approaches black. A very dark scene is a reason to prefer the RGB metric.

`missingTolerance` has no flag in the frozen 3.2 contract, so it can only be
changed in code. If wave 4 needs to tune it, 3.2 has to grow a flag first.

Every timer uses frame **timestamps**, never frame counts, so the rules are
identical at any FPS and any `--scale`.

### `pinLine` goes above the pinning thumb, not between the thumbs

This one cost an afternoon, so it is written down. The pin test is that **both**
tips are below the line. In a pin the pinning thumb rests *on top of* the pinned
one, so the line has to sit above the **pinner's** tip while still staying below
the thumbs' height in open play. In the sample fixture that means y = 125,
against a pinner at y ≈ 128, a pinned thumb at y ≈ 152, and open play at
y ≈ 90–96.

A line drawn in the gap *between* the two tips — y = 145 there — reads naturally
and is wrong. The pinner is above it, "both below" is never true, and **no pin
is ever declared**: the run comes out as `NEUTRAL` and `*_LEADING` with no pin,
no hold and no winner, and nothing anywhere reports an error. That is how the
fixture and `ThumbWarReferee` first disagreed on 158 of 299 rows with the code
on both sides correct.

So `pinLine` is a property of the shot, not of the algorithm, and it is the one
parameter worth setting by hand on every clip. Measure it with
`--preview-frame`: find the pinner's tip y during a real pin and put the line
just above it. An omitted `--pin-line` is guessed from the crop and says so on
stderr, because the symptom of a bad one is silence.

`SampleTracksRefereeTests.aPinLineBetweenTheTwoTipsMakesAPinImpossible` is
pinned to this mistake.

`leadMargin` needs the second threshold next to it. With a single number a
near-tie flickers between `NEUTRAL` and `*_LEADING` frame by frame: the gap
crosses the margin in both directions on nothing but tip noise. A lead has to
*open* by `leadMargin` and then holds until the gap collapses below
`leadRelease`. The hand-written fixture in
`processor/src/test/resources/thumbwar/` uses 12 px and 6 px.

---

## 6. Commands

```bash
# Build the processor (Linux natives only; the full set is gigabytes)
cd processor && mvn -DskipTests package -Djavacpp.platform=linux-x86_64

# Processor tests (fast; skips the footage scoreboard)
cd processor && mvn test

# Footage scoreboard (needs the clips in server/data/videos; takes minutes)
cd processor && mvn test -Dtest=FootageVerdictTests -DexcludedGroups=

# Thumb-war run: click the middle of each player's hand
java -jar processor/target/centroidFinder.jar clip.MOV C08060 60 out.csv \
    --seed=P1:146,1028 --seed=P2:738,1192

# Server: fast tests only (needs no ffmpeg, no processor jar)
cd server && mvn test -Dtest.excludedGroups=integration

# Server: the tests that launch real subprocesses
cd server && mvn test -Dtest.groups=integration

# Run the server (port 8081)
cd server && mvn spring-boot:run
```

---

## 7. Conventions

- **One branch per feature, PR into `main`.** Never commit to `main` directly.
- **New files beside old ones.** `VideoPipeline` and `CentroidCsvWriter` are
  tested and the existing app depends on them. The multi-target path is a
  parallel set of classes, not edits to those two.
- **Tests ship in the same PR as the code.** The processor suite is at 173 tests
  and CI enforces a floor on the count; a PR that drops it fails.
- **Fixtures are committed, never read from `data/`.** `data/` is gitignored, so
  anything a test needs lives in `src/test/resources`. See `server/TESTING.md`.
- **Anything needing an external binary gets `@Tag("integration")`**, so it skips
  locally and is *required* in CI.
