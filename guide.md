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

### 2.4 Temporal continuity

The geodesic result is checked against the previous frame before it is accepted.
A tip that jumps farther than a thumb can move in one frame is rejected and the
predicted position (last known plus velocity) is reported instead, marked
`PREDICTED`. This catches the cases where the mask breaks down for a frame.

### 2.5 When the blob does split

Two separate components above the minimum size is the easy case: assign each
component to whichever anchor it contains, and take the tip within each.

### 2.6 The honest limit

If the pinning thumb physically covers the pinned thumb's tip, no
silhouette-based method can find it — the pixels are not there.

The method degrades in the right direction: it returns the farthest *visible*
point of the pinned thumb, which is still on that thumb's own side and still
below the pinning thumb. The y-ordering stays correct, and the y-ordering is the
verdict. We report a slightly wrong *position* rather than a wrong *winner*.

Measure this against footage rather than trusting the paragraph above.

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
    [--color-cue=auto|off]
```

The four positional arguments and `--inset`/`--crop`/`--scale` already exist and
keep working unchanged. Everything from `--seed` onward is new.

Seeds, `--pin-line` and distances are in **full-frame source coordinates**, like
`--crop`, so they survive a change to `--scale`.

### 3.3 HTTP

```
GET  /api/videos                       (exists)
GET  /thumbnail/{filename}             (exists)
POST /process/{filename}               (gains parameters)
GET  /process/{jobId}/status           (exists)
GET  /sample/{filename}?x=X&y=Y        (new — the RRGGBB at that pixel)
```

New `POST /process` parameters — the two seeds are required, the rest optional:

```
p1Seed=X,Y   p2Seed=X,Y   crop=X,Y,W,H   scale=F   start=S   end=E
minSize=N    tipRadius=PX  pinLine=Y   pinHold=SEC   leadMargin=PX
pinDistance=PX   colorCue=auto|off
```

`targetColor` and `threshold` stay as they are — one shared skin color.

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
      authored `state` column assumes; the referee has to agree with them or the
      fixture stops being a usable test input

**Exit:** footage recorded, contracts agreed, sample CSV handed over.

---

### Wave 1 — Find the tips at all

The risky wave. Both halves are self-contained and neither needs the other.

**Seadrah:** tip extraction on synthetic shapes, no video involved.
- [ ] `BinaryMask` — binarize + crop into an `int[][]`, carrying the offset
      needed to map back to full-frame coordinates
- [ ] `GeodesicField` — BFS through the mask from a set of start pixels,
      returning a distance field. Same flood-fill machinery as
      `DfsBinaryGroupFinder`, different accumulation
- [ ] `AnchorLocator` — the mask's border-contact regions, each attributed to P1
      or P2 by the seed clicks
- [ ] `ThumbTipFinder` — per anchor, the centroid of the pixels within
      `tipRadius` of that anchor's geodesic maximum
- [ ] Tests: two rounded-rectangle "thumbs" over a "fist" mass, drawn in code
      and moved by hand into crossed and fully overlapping positions. The
      expected tips are known exactly, so these assert positions, not ranges

**Jaron:** seeds out of the UI, and the referee's rules.
- [ ] Click two points on the thumbnail to seed P1 and P2. `FrameOverlay`'s
      `toImagePoint` already converts a pointer event to frame pixels; this adds
      two markers and the pick order
- [ ] `GET /sample/{filename}?x=X&y=Y` — the RRGGBB at that pixel, reusing the
      cached first-frame path `ThumbnailController` already has
- [ ] `ThumbWarReferee` — the pure state machine from section 2 of
      `notes/goals.md`, over `(seconds, p1, p1src, p2, p2src)`. No video, no
      I/O, no dependency on the tracker, so it can be written now
- [ ] Referee tests on fabricated sequences: a clean pin and win, a pin broken
      just short of `pinHold`, jittery ties around `leadMargin`, a tip missing
      mid-pin, and neither thumb ever crossing the pin line

**Exit — the design gate.** On synthetic crossed thumbs, both anchors resolve to
the correct tips at every crossing angle, including full overlap. If they do
not, the order of fixes is: tighten the crop, then skeleton-based tip
extraction, then enable the color cue, then reconsider markers. **Do not build
wave 2 on a failing gate.**

---

### Wave 2 — Track them over time

**Seadrah:** turn per-frame tips into two time series.
- [ ] `TrackedTarget` — name, anchor, last known tip, velocity, optional color
- [ ] `TipTracker` — temporal continuity: velocity prediction, jump rejection,
      and the `SPLIT`/`MERGED`/`PREDICTED`/`MISSING` bookkeeping
- [ ] `TopNComponentSelector` — top N groups above a minimum size, for the split
      case and for noise filtering
- [ ] `MultiTargetPipeline` — iterates `Iterable<VideoFrame>` like
      `VideoPipeline`, reuses `FrameValidator`, emits two tips plus sources
- [ ] `MultiCentroidCsvWriter` — the format in 3.1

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

---

### Wave 3 — Wire it end to end

**Seadrah:** the CLI, including a single-frame mode.
- [ ] `ThumbWarApp` — CLI entry point, reusing the existing crop/scale parsing
- [ ] `--preview-frame=N` — run the tracker on **one** frame and print the two
      tips as JSON on stdout, instead of writing a CSV. This is what makes live
      tuning possible without a second implementation of the algorithm
- [ ] `--start` / `--end` time range
- [ ] `JobRunner` — pass the new flags through

**Jaron:** the parameters, the preview endpoint, and the tests.
- [ ] `GET /preview/{filename}?p1Seed=&p2Seed=&crop=&tipRadius=&minSize=` —
      invokes the jar's `--preview-frame` mode and returns the two tips as JSON.
      Tune `tipRadius` and `minSize` against a real frame with it
- [ ] `ProcessController` — accept and validate the new parameters, keeping the
      existing property that every possible 400 is checked *before* a job id is
      minted
- [ ] Expose the seeds, crop and referee parameters in the UI
- [ ] Mock-mode equivalents for `/sample` and `/preview`, so the UI still runs
      with `VITE_USE_MOCKS=true`
- [ ] Cypress coverage for the new flow: pick a video, click two seeds, drag a
      crop, submit, see a verdict

**Exit:** an end-to-end run from the UI produces a CSV with a `state` column and
a verdict, on at least one real clip.

---

### Wave 4 — Tune

**Together.** This wave is measurement, not construction.
- [ ] Run every recorded game and compare the verdict against what you saw by eye
- [ ] Tune the parameters below and **write the working values into the table**
- [ ] Note any game the referee gets wrong, and why

**Exit:** the verdict matches your eyes on every recorded game, or the
exceptions are written down with a reason.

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

Fill these in during wave 4.

| Parameter | Meaning | Value that worked |
|---|---|---|
| `minSize` | smallest group that counts; filters noise | |
| `tipRadius` | how much of the tip is averaged into the point | |
| `pinLine` | y below which a pin can be declared | |
| `pinHold` | seconds a pin must hold to win | |
| `pinDistance` | how close the tips must be to count as a pin | |
| `leadMargin` | y difference before the leader changes (hysteresis) | |
| max tip jump | per-frame movement beyond which a tip is rejected | |
| `missingTolerance` | how long a tip can be absent before state stops advancing | |

Every timer uses frame **timestamps**, never frame counts, so the rules are
identical at any FPS and any `--scale`.

---

## 6. Commands

```bash
# Build the processor (Linux natives only; the full set is gigabytes)
cd processor && mvn -DskipTests package -Djavacpp.platform=linux-x86_64

# Processor tests
cd processor && mvn test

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
