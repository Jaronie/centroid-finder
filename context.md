# Project context

Written for an LLM joining this repository. Dense and factual by intent. If you
are a human, `guide.md` is the readable version.

---

## 1. What this project is

A class project (SDEV 334). A Java pipeline that finds the centroid of a
color-matched region in an image or video, plus a Spring Boot server that
exposes it over HTTP.

**Current objective:** track two thumb tips through a thumb war and decide who
wins. See `notes/goals.md` for the goal list and `guide.md` for the agreed plan and
task split.

**Status:** footage is recorded (11 clips in `server/data/videos`, gitignored).
There are two tracking paths in `processor/`:

- **The CLI path** (`ThumbWarApp` → `MultiTargetPipeline`): the original
  geodesic design. Works end to end and is reachable through `JobRunner`.
- **The hand-split path** (`HandSplitFollower`): the newer approach, and the
  better one. It scores **6/8** on normal recorded rounds — all four no-winner
  rounds right, two of four win rounds right. **It runs only in the test
  scoreboard so far; it is not wired into the CLI yet.** That is the next code
  step, and it changes the clicks from thumbs to hands.

`guide.md` 2.8 explains the hand-split path in plain language and wave 4 has
the scoreboard and everything that was tried. The UI path is still missing.

Two people work on this. **Seadrah owns `processor/`** (plus `JobRunner`, which
builds the CLI command). **Jaron owns the server endpoints, the UI, and
`ThumbWarReferee`** — the referee is a Java file in `processor/` but is pure
logic over tip positions with no dependency on the imaging code. Respect that
boundary when proposing changes: do not restructure the other side's files to
make one side's job easier.

Seadrah answers *where are the thumbs*; Jaron answers *who is winning*.

---

## 2. Layout

Maven multi-module, Java 21.

```
processor/   the algorithms and the CLI apps. Produces a fat jar,
             target/centroidFinder.jar, via JavaCV/FFmpeg
server/      Spring Boot 4.1.2 REST API. Launches the jar as a SUBPROCESS;
             it never imports from processor/
```

The frontend is **a separate repository**:
<https://github.com/Jaronie/centroid-finder-frontend>. Nothing in this repo is
UI. That frontend is React + Vite + MUI, with Mocha unit tests and Cypress e2e
tests, and it talks to this server on port 8081 through the Vite dev proxy (so
the server needs no CORS config). It has a `VITE_USE_MOCKS=true` mode that fakes
the API and synthesizes a thumbnail, for working with the backend down.

**It contains a JavaScript port of this project's detection pipeline** —
`src/utils/binarize.js`, `distanceImageBinarizer.js`, `dfsBinaryGroupFinder.js`,
`croppingImageGroupFinder.js`, `group.js`, `pipeline.js` — so the browser can
binarize a frame live while the user drags sliders, instead of round-tripping to
the server. `test/binarizeAgreement.test.js` checks the fast JS binarizer
against the literal line-by-line translation of the Java.

**That duplication is a real maintenance constraint.** Any change to
`DistanceImageBinarizer`, `DfsBinaryGroupFinder` or
`CroppingImageGroupFinder` has a counterpart over there that must be kept in
agreement. Before proposing a new algorithm for the Java side, consider whether
it has to be mirrored in JS, and say so.

`notes/` holds planning and review material, not specification: `goals.md`,
`plan.md`, `polish.md`, `ideas.md`, `notes.md`, `options.md`,
`robotImprovements.md`, `humanImprovements.md`, `serverPlan.md`. Only
`notes/goals.md` and `guide.md` bind.

### Build and test

```bash
cd processor && mvn -DskipTests package -Djavacpp.platform=linux-x86_64
cd processor && mvn test
cd server   && mvn test -Dtest.excludedGroups=integration
cd server   && mvn test -Dtest.groups=integration
cd server   && mvn spring-boot:run      # port 8081
```

`-Djavacpp.platform=linux-x86_64` is not optional in practice: without it Maven
fetches every platform's natives, which is gigabytes.

**Do not run `mvn clean` in `processor/` casually.** It deletes
`target/centroidFinder.jar`, which the server and the server's integration tests
need, and rebuilding takes minutes.

---

## 3. Processor API

All in `io.github.jaronie.centroidFinder`.

### Interfaces

```java
interface ColorDistanceFinder { double distance(int colorA, int colorB); }
interface ImageBinarizer      { int[][] toBinaryArray(BufferedImage i);
                                BufferedImage toBufferedImage(int[][] i); }
interface BinaryGroupFinder   { List<Group> findConnectedGroups(int[][] image); }
interface ImageGroupFinder    { List<Group> findConnectedGroups(BufferedImage i); }
```

### Data

```java
record Coordinate(int x, int y)
record Group(int size, Coordinate centroid) implements Comparable<Group>
record VideoFrame(int index, double seconds, BufferedImage image)
```

`Group` carries **only size and centroid** — no bounding box, no pixel set. Any
shape-based work (the thumb-tip tracking in `guide.md` section 2) therefore
operates on the `int[][]` mask directly, not on `Group`.

`Group`'s natural order is descending by size, then by coordinate.

### Implementations

| Class | Role |
|---|---|
| `EuclideanColorDistance` | RGB euclidean distance. The default |
| `ChromaticityColorDistance` | distance with brightness divided out, for uneven light. `--color-metric=chroma`. **See §5** |
| `DistanceImageBinarizer` | pixels within `threshold` of a target color → 1. **Performance-critical; see §5** |
| `DfsBinaryGroupFinder` | connected components, iterative stack-based flood fill |
| `BinarizingImageGroupFinder` | binarize → group → sort |
| `CroppingImageGroupFinder` | restricts the search to a rectangle, maps centroids back to full-frame. Decorator over `ImageGroupFinder`. Has `fromInset(...)` |
| `ScalingImageGroupFinder` | divides centroids by the decode scale, back to source coordinates. Outermost decorator |
| `LargestComponentSelector` | `select(List<Group>) -> Optional<Group>`, with a minimum size |
| `FrameExtractor` | `Iterable<VideoFrame>` + `AutoCloseable` over a video. Single-use. Optional decode scale |
| `FrameValidator` | `validate(VideoFrame) -> ValidationResult(valid, reason)`; checks dimensions, null image, null frame |
| `VideoPipeline` | per frame: validate → find groups → write largest centroid or `-1,-1` |
| `CentroidCsvWriter` | `seconds,x,y`; `NO_CENTROID = -1`; `writeMissing(seconds)` |
| `VideoSummaryApp` | CLI for video |
| `ImageSummaryApp` | CLI for a single image |
| `Main` | jar entry point; dispatches to `ThumbWarApp` or `VideoSummaryApp` |

### The two-thumb path

Built in parallel with the single-target classes above, never replacing them.
Waves 1–3 of `guide.md` are complete; see section 4 there for status.

| Class | Role |
|---|---|
| `BinaryMask` | immutable `int[][]` + crop offset; `isForeground`, `isOnBorder`, `toFullFrame` |
| `GeodesicField` | multi-source BFS **through** the mask, 4-connected. `UNREACHABLE = -1`, `farthestWhere`, `tipRegion`, `centroidOf` |
| `Anchor` / `AnchorLocator` | border-contact regions, attributed to P1/P2 by the seed clicks. Scores both pairings jointly; snaps near-miss clicks |
| `ThumbTip` / `ThumbTipFinder` | per anchor, the centroid of pixels within `tipRadius` of the geodesic maximum. **Pixel ownership is per-pixel:** a pixel belongs to whichever anchor reaches it in fewer steps |
| `TrackedTarget` | per-thumb state: last tip, velocity, and remembered momentum |
| `TipTracker` | velocity prediction, 2×2 pairing assignment, jump rejection, and the `SPLIT`/`MERGED`/`PREDICTED`/`MISSING` bookkeeping. **This is where P1/P2 identity is decided** |
| `TipSource` / `GameState` / `TipResult` / `FrameTips` | the CSV's value types. `TipResult` validates that `-1,-1` ⇔ `MISSING` |
| `GameReferee` | one method, `GameState judge(FrameTips)`. The seam to Jaron's half; `GameReferee.NEUTRAL` is the no-op |
| `ThumbWarReferee` | Jaron's referee: lead hysteresis, pin timing, win. Pure logic, stateful across frames |
| `TopNComponentSelector` | top N groups above a minimum size |
| `MultiCentroidCsvWriter` | the 3.1 format. **Converts tips to source coordinates before the referee sees them** |
| `MultiTargetPipeline` | per frame: validate → mask → anchors → tips → track → judge → write |
| `LengthScale` | the length unit: distance thresholds as fractions of measured arm width. **See §5** |
| `ThumbWarOptions` / `FrameRange` / `TipJson` | CLI parsing, the `--start`/`--end` filter, preview JSON |
| `ThumbWarApp` | the two-thumb CLI, full-clip and single-frame preview modes |

### The hand-split path (newer; scoreboard only for now)

| Class | Role |
|---|---|
| `HandSplitFollower` | the current tracker. Takes two **hand** clicks. Each frame: move the hand points by measured motion, split the hands, find each tip, decide pins. Reports the pinned thumb as MISSING. `lastDiag()` gives every check for a frame |
| `WatershedSplitter` | splits touching hands: floods from seeds through skin, easiest pixels first (cost = edge strength + local darkness), so floods meet at creases. Options: seed from arm edges, carry-over of last frame's regions, loose-skin fill |
| `RednessShareBinarizer` | skin = r/(r+g+b) in 0.405–0.50, r>g>b. `isLooseSkin` is a wider test (0.39–0.54, no g>b) used **only** for pixels grown a few px out from strict skin |
| `ThumbWarReferee.Config.pinningOnlyWhenCovered()` | referee mode where pins come only from a MISSING (covered) thumb, never from tip heights |
| `ThumbSplitFollower` | earlier version that seeds the split from the thumb tips. Kept for comparison |
| `ThumbTipFollower`, `ThumbPointTracker`, `BackgroundSubtractor`, `ExtremityAnchorLocator`, `ChromaticityColorDistance` | tried and set aside; see `guide.md` wave 4 for why |

### CLIs

```
# single target (unchanged, still used by the server's existing path)
java -jar centroidFinder.jar <video> <hexRRGGBB> <threshold> [out.csv] \
    [--inset=N | --crop=X,Y,W,H] [--scale=F]

# two thumbs (guide.md 3.2)
java -jar centroidFinder.jar <video> <hexRRGGBB> <threshold> [out.csv] \
    [--inset=N | --crop=X,Y,W,H] [--scale=F] \
    --seed=P1:X,Y --seed=P2:X,Y [--start=S] [--end=E] \
    [--min-size=N] [--tip-radius=PX] \
    [--pin-line=Y] [--pin-hold=SEC] [--lead-margin=PX] [--pin-distance=PX] \
    [--color-cue=auto|off] [--color-metric=rgb|chroma] [--preview-frame=N]
```

`Main` is the jar's entry point (`<jar.mainClass>` in `processor/pom.xml`) and
routes on the arguments: any `--seed=` or `--preview-frame=` means thumb-war
mode, otherwise `VideoSummaryApp`. The positional form is byte-for-byte
unchanged, which is what keeps the existing server path working.

Seeds, `--pin-line` and the distances are in **source** pixels, like `--crop`,
so they survive a change to `--scale`.

Hex is bare `RRGGBB`, no `#` — it goes through `Integer.parseInt(hex, 16)`.

Decorator order in `VideoSummaryApp` is load-bearing:
`Scaling( Cropping( Binarizing(...) ) )`. The crop offset must be undone before
the scale, so scaling is **outermost**. Crops are given in source pixels and
scaled inward for the decoder.

---

## 4. Server API

`io.github.jaronie.centroidServer`. Port 8081 (8080 is taken on the dev
machine).

```
GET  /api/videos                      list of videos in app.videos-dir
GET  /thumbnail/{filename}            first frame as JPEG, cached, via ffmpeg
GET  /sample/{filename}?x=X&y=Y       the RRGGBB at that pixel of the first frame
POST /process/{filename}?targetColor=RRGGBB&threshold=N   -> 202 + jobId
GET  /process/{jobId}/status          job status; 404 for an unknown id
GET  /videos/**, /results/**          static
```

Still to be built, both Jaron's (`guide.md` wave 3): `GET /preview/{filename}`,
which shells out to the jar's `--preview-frame` mode, and the thumb-war
parameters on `POST /process`.

Config is `AppProperties` (`@ConfigurationProperties(prefix="app")`):
`videos-dir`, `jar-path`, `results-dir`, `thumbnail-cache-dir`, `logs-dir`,
`ffmpeg-path`. Relative paths resolve against the launch directory, which is
`server/` under `mvn spring-boot:run`.

`JobRunner` builds `java -jar <jar> <video> <color> <threshold> <out>` and runs
it with `ProcessBuilder`, redirecting both streams to a per-job log. **It is the
seam between the two modules: a new CLI flag means a change here.**

It has two `run(...)` overloads. The original four-argument one is the
single-target path. The five-argument one takes a `JobRunner.ThumbWarParams`
record and appends the thumb-war flags via `addThumbWarFlags`, emitting the two
required seeds first and then only the optional flags that are non-null —
`ThumbWarParams.none()` makes it behave like the old path.
`JobRunnerCommandTest` asserts the built command without launching anything,
and is deliberately untagged so it runs in the unit pass.

Two invariants worth preserving:

- **`ProcessController` validates everything that could be a 400 *before* a job
  id is minted.** Once 202 is sent, 400 is no longer available.
- **The jar reports some failures on stderr while still exiting 0**, so the
  per-job log is often the only evidence of what went wrong. `JobRunner`
  inspects output, not just the exit code.

Spring Boot 4 relocations that trip people up: `TestRestTemplate` is in
`org.springframework.boot.resttestclient`; Jackson is Jackson 3 under
`tools.jackson.databind`; the starter is `spring-boot-starter-webmvc`. The server
deliberately does **not** depend on `spring-boot-restclient` — tests use the JDK
`HttpClient` instead of adding it.

---

## 5. Invariants and traps

Each of these was found the hard way. Do not undo them.

**y grows downward.** The *winning* thumb has the *smaller* y. Easy to invert.

**`DistanceImageBinarizer` has a fast path.** Per-row `Raster.getPixels` plus
squared-distance comparison, about 6x faster, byte-identical output. It holds
only because of three guards:
- it uses `Raster.getPixels`, **not** the `DataBuffer` directly. A sub-image
  shares its parent's array at an offset and keeps the parent's scanline stride,
  so a naive sequential walk gives wrong results on cropped images — which
  `CroppingImageGroupFinder` passes in constantly;
- grayscale and indexed images fall back to `getRGB`, because their samples are
  luminance values and palette indices, not color components. Guarded on
  `ColorSpace.TYPE_RGB && numBands >= 3`;
- the squared-distance shortcut applies **only** to exactly
  `EuclideanColorDistance` (exact class match, not `instanceof`), because an
  injected or subclassed metric may not behave like a distance. Tests inject
  custom finders and assert which colors they were called with.
- `threshold <= 0` returns early: squaring a negative threshold inverts the
  comparison and whitens the image.

**`FrameExtractor` snaps decode widths down to a multiple of 64.**
`Java2DFrameConverter` infers channel count as `imageStride / imageWidth` by
integer division. FFmpeg pads rows, and at small widths that quotient reaches 4,
so the converter builds a corrupt 4-channel image from 3-channel data with no
error raised. Multiples of 64 were measured to come back with
`stride == width * 3` exactly. Below 64 it decodes at native size instead.
`scaleX()`/`scaleY()` report the **measured** scale, which can differ from the
requested one.

**`--scale` has a non-uniform accuracy cost.** Median error ~2.2 px at 0.5, but
2.6% of frames land >100 px off because shrinking perturbs each group's pixel
count and can flip which group is largest — the pipeline then reports a
different object. This is the largest-group-selection fragility, provoked rather
than caused by scaling. Prefer a tighter crop over an aggressive scale.

**`VideoPipeline` writes exactly one row per frame**, so the time axis stays
continuous. The single exception is a `null` frame, which is counted invalid and
logged but produces no row, because a row is keyed on `seconds()` and a null
frame has no timestamp. A real `FrameExtractor` never yields null.

**`FrameValidator` checks the full frame size, not the crop.** Cropping narrows
where groups are searched for, not what counts as a usable frame. A target whose
crop region is empty must report *missing*, not fail the frame.

**Decoding is not the bottleneck.** Measured: 0.9 ms/frame to decode versus
8.5 ms to binarize before the optimization. Seeking to skip frames is
counterproductive — ~26 ms per seek, and the sample video has 62 keyframes in
11,477 frames. Do not propose frame-skipping as a speedup without measuring.

**Timers use frame timestamps, never frame counts.** That keeps behavior
identical at any FPS and any `--scale`.

**`pinLine` goes ABOVE the pinning thumb, not between the two thumbs.** The pin
test is that *both* tips are below the line, and the pinner rests on top of the
pinned one, so a line drawn in the gap between them is never satisfied and **no
pin is ever declared** — the run comes out all `NEUTRAL`/`*_LEADING`, with no
winner and no error anywhere. This produced 158 disagreeing rows between
`sample-tracks.csv` and `ThumbWarReferee` with the code on both sides correct.
When a run reports no pin, check `pinLine` against the *pinner's* tip y before
suspecting the tracker or the referee. `pinLine` is a property of the shot and
wants setting per clip with `--preview-frame`; an omitted `--pin-line` is
guessed from the crop and says so on stderr. Guarded by
`SampleTracksRefereeTests.aPinLineBetweenTheTwoTipsMakesAPinImpossible`.

**`leadMargin` needs a second, smaller release threshold.** With one number a
near-tie flickers between `NEUTRAL` and `*_LEADING` every frame on nothing but
tip noise. A lead opens at `leadMargin` and holds until the gap falls below
about half that. 12 px / 6 px in the fixture.

**The referee works in source coordinates.** `MultiTargetPipeline` converts tips
back to source pixels *before* `referee.judge(...)`, which is what lets
`pinLine` and `pinDistance` keep their meaning at any `--scale`. Do not add a
scale conversion on the referee's parameters; `ThumbWarApp.refereeConfig` has
tests asserting there is none.

**Distance thresholds are fractions of measured arm width, not pixels.**
`leadMargin`, `pinDistance` and max tip speed were picked on a 568x320 clip and
the footage is 1080x1920, so they were all about a third of what they should
be. `LengthScale` expresses them as fractions of the width of an arm where it
crosses the crop border -- which `AnchorLocator` already computes, since an
anchor is exactly that run of border pixels -- so they transfer across
resolutions and camera distances. `ThumbWarApp` measures it with a short extra
decode pass before the run and takes the median. Do not reintroduce absolute
pixel defaults for these.

**Skin under uneven light is not separable in RGB.** On the recorded footage
the shadowed side of the clasp -- where the thumbs are -- sits further from lit
skin (72) than the background wall does (56), so no threshold separates them
and masks come out with the clasp punched out. `ChromaticityColorDistance`
divides brightness out and leaves skin at 0-4.5 against wall at 8.4-9.5. It is
opt-in via `--color-metric=chroma` and its thresholds are NOT interchangeable
with the RGB ones -- roughly a quarter of the value. It gets noisy on near-black
pixels, so a very dark scene is a reason to prefer RGB.

**A pin is a shape, not a proximity.** Testing it as one euclidean distance
cannot tell thumbs stacked one on another from thumbs side by side at the same
height, and that let a ten-second stalemate report a winner. `ThumbWarReferee`
now tests horizontal closeness and vertical separation separately. See
`guide.md` 2.7.

**`ThumbWarReferee` is terminal on the first win**, so a clip containing
several games can only ever report game one. `full_tw_tests.MP4` is such a
clip. Nothing resets the referee between games yet, and the CSV has no notion
of where one game ends.

**Nothing in `guide.md` section 5 is tuned.** Every parameter default is a
guess — specifically, the numbers the hand-written fixture was authored against.
`ThumbWarApp` prints the set it used on stderr. Treat a verdict as provisional
until wave 4 has measured these against real footage.

**Lessons from the recorded footage (hand-split path).** Each of these cost a
day; keep them.

- **The phone was handheld.** Anything that assumes the frames line up -- a
  learned background, a fixed pin line, a fixed crop -- breaks.
- **Skin is not one colour.** Use the redness share band, not distance from a
  target colour. Shadowed skin often fails even the band (blue >= green), so
  holes are filled with the loose test, grown only a few pixels from real skin.
- **Grow each hand from the hand, not the thumb.** Seeds at the tips sit a few
  pixels apart during a pin, and the split then follows any nearby wrinkle.
- **"Tracked on 99% of frames" can be false.** Template tracking held high
  confidence while drifting onto the other hand. Look at rendered frames.
- **The pinned thumb is mostly hidden.** Its "highest point" becomes its
  knuckle, nearly as high as a raised thumb. This is why two win rounds fail.
- **Judge "down" against each player's own raised thumb**, not a line in the
  frame. Hands move hundreds of pixels during a game.
- **Decisions need memory.** Who is on top is decided over half a second, or a
  single bad frame flips the pinner and restarts the 3-second count. But
  holding a *pin* through gaps also held false pins -- do not do that.
- **"Other hand on top of your tip" cannot decide a pin alone.** In clasped
  hands it is true most of the time even with no pin (97% of `dance.MOV`).

---

## 6. Testing

The processor suite is at **399 tests** (2 skipped, plus the footage integration tests); the server has **79 unit**
and **19 integration**. CI enforces a floor on both counts, so a change that
drops the count fails even if nothing is red.

Conventions:

- **Fixtures are committed to `src/test/resources`, never read from `data/`.**
  `data/` is gitignored. `server/.../support/TestEnv.java` is the single place
  that knows about external prerequisites: it copies the committed test clip,
  locates the processor jar (default path or `-Dcentroid.processor.jar=...`), and
  probes ffmpeg by running `ffmpeg -version` — which is how the server resolves
  it, via `PATH` through `ProcessBuilder`.
- **Missing prerequisites abort (skip) rather than fail**, so a developer without
  the jar built sees a skip. **CI then treats any skip as a failure**, so the
  leniency never reaches a branch.
- **`@Tag("integration")` for anything needing an external binary.** Selected by
  pom properties `test.groups` / `test.excludedGroups`, not a Maven profile.
- Two GitHub Actions workflows: `run-tests.yml` (processor) and
  `server-tests.yml` (server, `unit` then `integration`). Both `mvn clean`
  first, because Surefire overwrites reports per class but never deletes reports
  for classes that did not run — stale XML would inflate the gate.
- The count floor is not redundant with the skip check: an assumption failing in
  `@BeforeAll` **aborts the class and leaves no report at all**, which is
  invisible rather than skipped.
- Prefer synthetic `BufferedImage`s built in code over recorded fixtures. Most
  of the suite works that way, and it is why the sub-image and
  grayscale/indexed bugs above were caught before shipping.
- **`processor/src/test/resources/thumbwar/sample-tracks.csv` is a contract
  between the two halves**, not an ordinary fixture: it is what Jaron's UI
  renders against. Its *positions* are authored by hand in `sample-tracks.py`;
  its `state` column is **derived** from them by a Python state machine written
  independently of `ThumbWarReferee`, and `SampleTracksRefereeTests` asserts the
  Java referee reproduces all 299 states. Edit the script, never the CSV. The
  `j()` jitter calls draw from one shared stream, so reordering them moves every
  point in the file. Hand-asserted states drifted out of agreement once already,
  which is why they are no longer hand-asserted.
- **`FootagePointVerdictTests` is the scoreboard for the hand-split path.** Run
  `mvn test -Dtest=FootagePointVerdictTests -Dtest.groups=integration` in
  `processor/`. Expected results are in `thumbwar/clips.tsv` (`EDGE:` rows are
  shown but not scored); the user's hand clicks are in `thumbwar/handclicks.tsv`.
  Current: 6/8.
- **`FootageVerdictTests` scores the recorded clips against what they actually
  show**, listed in `processor/src/test/resources/thumbwar/clips.tsv`. It is
  `@Tag("integration")` and skips when the clips are absent, since
  `server/data/videos` is gitignored. Every parameter it uses is derived by one
  rule applied blind to all clips (`ClipHarness`): a scoreboard built from
  per-clip hand-tuned values would measure the tuning, and the whole reason the
  harness exists is that the verdicts turned out to be decided by the
  parameters rather than by the footage. P1 is always the leftmost player.
- `server/TESTING.md` is the longer version of this section.

---

## 7. Conventions

- **One branch per feature, PR into `main`.** No direct commits to `main`.
- **Add files beside existing ones rather than editing tested classes.**
  `VideoPipeline` and `CentroidCsvWriter` are relied on by the shipped apps and
  their tests; the multi-target path is a parallel set of classes.
- **Tests ship in the same PR as the code.**
- Comments explain *why*, and particularly record measurements and rejected
  alternatives. Several classes carry the numbers that justify their design.
  Keep that style; do not strip it.
- Commit messages are prose explaining the reasoning, not just a summary of the
  diff.

---

## 8. The current task, and the reasoning behind it

Full plan in `guide.md`. The parts an LLM is most likely to get wrong:

**No markers on the thumbs, and no color-based identity.** The bar we set is
that *one person must be able to thumb-war themself* — two thumbs, same skin,
same lighting. So nothing load-bearing can be color-based. Do not propose
"give each thumb a different color" as the solution; it was considered and
rejected as a props requirement, and it is kept only as an escape hatch
(`TrackedTarget` holds an optional color override).

**The merge is the whole problem.** Two same-colored thumbs in contact form one
connected component with one centroid, and contact is exactly what a pin is. Do
not propose "take the two largest groups" — during a pin there is only one.

**The chosen approach: geodesic tips from per-arm anchors.** Crop tightly around
the clasped hands; the skin blob exits the crop on two sides, one arm each;
those border-contact regions are the anchors; BFS *through the mask* from each
anchor yields a distance field; each thumb's tip is the farthest point from its
own anchor. A path from P1's arm to P2's tip must cross the contact bridge and
traverse P2's hand, so it is much longer than the path to P1's own tip — which
is why each anchor keeps finding its own thumb through a merge. The reported
point is the **centroid of the pixels within `tipRadius` of the geodesic
maximum**, not a single extreme pixel.

Cost is roughly one BFS over the crop per frame, the same order as binarizing
it.

One correction to the paragraph above, found by measurement: the geodesic field
reliably finds the two tips, but it does **not** reliably say which tip is
whose. On a symmetric X crossing the two labels come back exactly swapped, and
no per-frame method on a silhouette can fix that — which thumb is in front is
depth information the silhouette does not contain. Three approaches were built
and measured and rejected (turn penalties, jump rejection, skeletonisation);
`guide.md` 2.4.1 records each and why.

**Identity is therefore settled in `TipTracker`, from momentum, not per frame.**
Pixel ownership in `ThumbTipFinder` is decided per pixel by which anchor reaches
it in fewer steps; the P1/P2 *labels* are then reassigned by the tracker, which
scores both pairings against each target's predicted position. Do not
re-litigate this in the per-frame code. The one known weak spot is a long
motionless dwell, where there is no momentum to carry the identity through.

**The tip algorithm is implemented once, in Java.** The frontend's JS port
covers only the binarizer and group finder, for live mask preview. Tips for a
single frame come from the CLI's `--preview-frame=N` mode via
`GET /preview/{filename}`. Do not propose porting the geodesic code to
JavaScript; keeping two BFS implementations in agreement was considered and
rejected.

**Known limit, and it is worse than first assumed.** The original claim was that
if the pinning thumb occludes the pinned tip, the method returns the farthest
*visible* point of that thumb, still on the correct side and still below the
pinner, so the y-ordering — the actual verdict — survives.

**Measured on `thumb-war.mp4`, that is false.** Through the clasped stretch the
two reported tips collapse onto each other, 3–5 px apart, with the y gap at 0–1
px for seconds at a time. It is not a slightly wrong position; it is one visible
tip being reported twice.

It degrades safely, which is the part worth keeping: with no vertical gap there
is no leader, and with no leader the referee declares no pinner, so a run ends
`NEUTRAL`/`*_LEADING` rather than naming a wrong winner. The failure mode is a
refusal to call it.

The consequence is a **footage constraint, not a bug to fix in code**: a clip
where the pinned thumb leaves the silhouette cannot produce a win verdict at any
tuning. The camera has to be far enough side-on that the pinned tip stays
visible. Do not try to solve this in the algorithm — and do not restore the
optimistic version of this paragraph. `guide.md` 2.6 carries the measurement.

**Do not reach for OpenCV feature tracking, optical flow, or an ML model.** This
is a class project built on its own primitives; a BFS over an `int[][]` fits the
codebase and the grading. Skeleton/medial-axis extraction is the sanctioned
fallback if geodesic maxima prove unstable.

The frozen CSV, CLI and HTTP contracts are in `guide.md` section 3. Both people
code against them; do not change them unilaterally.
