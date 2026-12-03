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
| `EuclideanColorDistance` | RGB euclidean distance |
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

### Existing CLI

```
java -jar centroidFinder.jar <video> <hexRRGGBB> <threshold> [out.csv] \
    [--inset=N | --crop=X,Y,W,H] [--scale=F]
```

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
POST /process/{filename}?targetColor=RRGGBB&threshold=N   -> 202 + jobId
GET  /process/{jobId}/status          job status; 404 for an unknown id
GET  /videos/**, /results/**          static
```

Config is `AppProperties` (`@ConfigurationProperties(prefix="app")`):
`videos-dir`, `jar-path`, `results-dir`, `thumbnail-cache-dir`, `logs-dir`,
`ffmpeg-path`. Relative paths resolve against the launch directory, which is
`server/` under `mvn spring-boot:run`.

`JobRunner` builds `java -jar <jar> <video> <color> <threshold> <out>` and runs
it with `ProcessBuilder`, redirecting both streams to a per-job log. **It is the
seam between the two modules: a new CLI flag means a change here.**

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

---

## 6. Testing

The processor suite is at **173 tests**; the server has **66 unit** and **19
integration**. CI enforces a floor on both counts, so a change that drops the
count fails even if nothing is red.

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

**The tip algorithm is implemented once, in Java.** The frontend's JS port
covers only the binarizer and group finder, for live mask preview. Tips for a
single frame come from the CLI's `--preview-frame=N` mode via
`GET /preview/{filename}`. Do not propose porting the geodesic code to
JavaScript; keeping two BFS implementations in agreement was considered and
rejected.

**Known limit, already accepted:** if the pinning thumb physically occludes the
pinned tip, the method returns the farthest *visible* point of that thumb. That
is still on the correct side and still below the pinning thumb, so the
y-ordering — the actual verdict — survives. Report a slightly wrong position
rather than a wrong winner.

**Do not reach for OpenCV feature tracking, optical flow, or an ML model.** This
is a class project built on its own primitives; a BFS over an `int[][]` fits the
codebase and the grading. Skeleton/medial-axis extraction is the sanctioned
fallback if geodesic maxima prove unstable.

The frozen CSV, CLI and HTTP contracts are in `guide.md` section 3. Both people
code against them; do not change them unilaterally.
