# Phase 8 — Create Railway Geometry Research

## 1. Purpose

Establish which railway geometry Create 6.0.10 actually accepts for a train to *navigate and
physically traverse*, before changing the production route planner. Graph connectivity is explicitly
treated as insufficient evidence.

## 2. Sources

| # | Source | Version | What it established | Confidence |
|---|---|---|---|---|
| 1 | `Navigation.java` — https://github.com/Creators-of-Create/Create/blob/mc1.21.1/dev/src/main/java/com/simibubi/create/content/trains/entity/Navigation.java | `mc1.21.1/dev` @ `00685161` | Path search expansion, joint gate, directed-edge reuse, station approach test | High (source + runtime) |
| 2 | `TrackEdge.java` — `.../content/trains/graph/TrackEdge.java` | same | `canTravelTo` dot > 7/8, quarter-chord `getDirection` | High (source + measured) |
| 3 | `TrackGraph.java` — `.../content/trains/graph/TrackGraph.java` | same | Two directed `TrackEdge` objects per connection | High |
| 4 | `TrackGraphHelper.java` — `.../content/trains/graph/TrackGraphHelper.java` | same | Station edge location orientation (`backNode`,`frontNode`) and corner-radius derivation | High |
| 5 | `TrackTargetingBehaviour.java` — `.../content/trains/track/TrackTargetingBehaviour.java` | same | Station marker direction, `createEdgePoint`, `reverseEdge` rule | High |
| 6 | `GlobalStation.java`, `TrackEdgePoint.java`, `SingleBlockEntityEdgePoint.java` | same | `canApproachFrom`/`isPrimary` semantics | High |
| 7 | `BezierConnection.java` — `.../content/trains/track/BezierConnection.java` | same | Cubic Bezier handles derived from endpoint axes; `determineHandles` radius/factor | High |
| 8 | `TrackTargetingBlockItem.java` | same | Player-facing station selection sets `TargetDirection` from the clicked track half | High |
| 9 | Installed `create-1.21.1-6.0.10.jar` running on the dedicated server | 6.0.10 | All rules above reproduced at runtime on 6.0.10 | High |
| 10 | Create Wiki / community guides / videos | — | **Not consulted in this attempt** | None |

Source code and controlled experiments were the evidence base. Community documentation, wiki pages
and video demonstrations were *not* consulted, so no community-derived dimension is asserted here;
see §8 for the resulting gaps.

## 3. How Create represents a curve

A curve between two track endpoints is a cubic Bezier (`BezierConnection`). Its control points are
`start`, `start + axis1*h`, `end + axis2*h`, `end`, where `axes` are the outgoing tangents of the
track block at each end and `h` is a single handle length computed from the turn angle:

```java
double factor = 4 / 3d * Math.tan(Math.PI / (2 * n));   // n = 2π / angle
radius = Math.abs(intersect[1]);
handleLength = radius * factor;
```

So a 90° curve is a circular-arc approximation whose radius is the distance from the corner's
tangent-line intersection. **The geometry is defined by the two endpoint positions and the two
endpoint tangents** — nothing else. Two consequences follow:

1. A curve is only tangent to an adjacent straight when the curve's endpoint tangent equals that
   straight's direction.
2. The endpoint positions must be the tangent points of the arc, not the corners of the outer box.

## 4. Documented-and-verified construction rules

### Rule 1 — a quarter-circle corner must start one radius before the corner

For a corner at `A` with incoming direction `t` turning left, the arc ends at

```text
B = A + r * perpLeft(t) + r * t
```

| Corner | `A` | `t` | left/right | `B = A + r·perp + r·t` |
|---|---|---|---|---|
| 1 | (40,0) | +x | left | (48,8) |
| 2 | (48,24) | +z | left | (40,32) |
| 3 | (16,32) | -x | left | (8,24) |
| 4 | (8,8) | -z | left | (16,0) |

Each arc's outgoing tangent is `perpLeft(t)`, which is perpendicular to the incoming direction, so the
straight→curve and curve→straight joints are true tangent continuations.

### Rule 2 — the straight must stop at the arc's tangent point

The original Phase 8 oval failed because the south straight ran to the *outer* corner `(64,16)` and
the arc then ran from `(64,16)` back to `(56,24)` with start tangent `(-1,0,0)`. That arc is
geometrically a valid quarter circle, but it is tangent to the incoming straight in the **opposite**
direction: a train arriving eastbound would have to reverse. Measured at runtime:

```text
48,16 -> 64,16 -> 56,24   dot = -0.980   BLOCKED
48,16 -> 64,16 -> 65,16   dot =  1.000   ok        (dead-end stub)
```

### Rule 3 — joints must stay under about 29°

Create uses a quarter-edge chord, so:

| Joint | Chord dot | Accepted |
|---|---|---|
| straight → quarter circle (tangent) | ≈ 0.98 | yes |
| straight → straight | 1.00 | yes |
| straight → straight at 90° | 0.00 | no |
| straight → curve pointing back | ≈ -0.98 | no |

At runtime the validated oval reported only `0.980` and `1.000` at every joint, and Create started
navigation.

### Rule 4 — the station's approachable side is opposite its marker direction

A station is accepted as a destination only if the train exits the station's edge through
`edgeLocation.getSecond()`, which is the end opposite the marker's target direction. Practical rule:

- a **source** marker points along the departure direction;
- a **destination** marker points **against** the arrival direction;
- both must be set at placement time, because Create's `createEdgePoint` returns an existing point
  and ignores a later direction change (see the pathfinding analysis, §4.1).

### Rule 5 — a one-way train cannot reverse on a ring

Because the search never reuses a directed edge, a forward-only train on a closed loop must find the
destination ahead of it. A destination whose primary side sits behind the loop's travel direction is
unreachable no matter how connected the graph is.

## 5. Validated reference layout

A rounded rectangle, outer 48 × 32 blocks, corner radius 8, four left-hand quarter circles:

| Element | Coordinates (base-relative) |
|---|---|
| South straight | z = 0, x = 16 … 40 |
| Corner 1 | (40,0) → (48,8), tangents +x → +z |
| East straight | x = 48, z = 8 … 24 |
| Corner 2 | (48,24) → (40,32), tangents +z → -x |
| North straight | z = 32, x = 16 … 40 |
| Corner 3 | (16,32) → (8,24), tangents -x → -z |
| West straight | x = 8, z = 8 … 24 |
| Corner 4 | (8,8) → (16,0), tangents -z → +x |

Resulting Create graph on the dedicated server (12 nodes, one component):

```text
32,16  48,16  57,16  64,24  64,32  64,41  57,48  48,48  32,48  24,41  24,32  24,24
```

Create inserts extra nodes at `57,16` / `57,48` / `24,41` / `64,41` for the arc ends; they are part
of the same edges and do not affect traversal.

Stations placed on the two long straights:

| Station | Block | Target track | Marker direction | Primary side |
|---|---|---|---|---|
| Loop Source | (24,0,1) | (24,0,0) | +x | west end |
| Loop Destination | (28,0,33) | (28,0,32) | -x | east end |

## 6. Test matrix (geometry experiments)

Statuses use `PASS` / `FAIL` / `BLOCKED` / `NOT VERIFIED` / `NOT IMPLEMENTED`.

| ID | Layout | Curve config | Stations | Train | Graph | Pathfinding | Movement | Status |
|---|---|---|---|---|---|---|---|---|
| A | Straight baseline | none | two on straight | two-way | connected | path found | traversed, delivered (partial-5) | **PASS** |
| B | Minimal straight–curve–straight | one quarter circle, r8 | destination marker pointing backwards (flip was a no-op) | two-way | 7 nodes, one component | `no path` | none | **FAIL** (station gate) |
| D | Oval, original | four arcs, one radius offset (hairpin joints) | destination backwards | one-way | 14–15 nodes | `no path` | none | **FAIL** (joint gate) |
| G | Oval, corrected | four true quarter circles, r8 | source along travel, destination against travel | one-way, 2 carriages | 12 nodes, one component | path found, `IN_TRANSIT` | ring traversed, cargo delivered | **PASS** |
| E | S-curve | — | — | — | — | — | — | **NOT IMPLEMENTED** |
| F | P-shaped turnaround (junction) | earlier manual P layout | inherited (marker directions unverified) | one-way | 14 nodes, degree-3 junction | `no path` | none | **FAIL — not retested with corrected geometry/station orientation** |
| H | Junction branching | — | — | — | — | — | — | **NOT IMPLEMENTED** |
| I | Station approach variations | — | — | — | — | — | — | **NOT IMPLEMENTED** |

Experiment B's graph contained a valid quarter circle; its failure is attributed to the station's
primary side pointing away from travel combined with the ineffective re-target, not to the arc. It
was not rebuilt after the station fix.

## 7. Compatibility with Create 6.0.10

All rules above were reproduced on 6.0.10 at runtime: the `-0.980` rejection, the `0.980` acceptance,
the primary-side/`canApproachFrom` block, the no-op re-target, and the successful navigation and
traversal. The source tree inspected is `6.0.11-dev`; the differences in these classes do not affect
the observed behaviour.

## 8. Unresolved questions and gaps

| Question | Status |
|---|---|
| Minimum workable corner radius | **Not established.** Only radius 8 was validated. No source fixes a minimum; do not hardcode one. |
| Behaviour at radius 3–7 | Not tested |
| S-curves with zero straight separation | Not tested |
| P-shaped turnaround with a real junction | Not retested after the geometry/station fixes |
| Junction branch pathfinding | Not tested |
| Community-recommended dimensions | Not consulted |
| Community claims about station arrow orientation | Not consulted; our rule is derived from source and runtime only |
| Whether a double-ended train can reverse out of a loop | Not tested |

## 9. Resulting constraints for the planner

Encoded as `RailwayCurveGeometry` (unit-tested):

1. every corner is a quarter circle whose end point is `start + r·perp + r·t`;
2. consecutive tangents must satisfy the `> 7/8` joint rule;
3. straights must stop at the arc's tangent point, never at the outer box corner;
4. the destination marker must point against the arrival direction;
5. a one-way train's route must not require reusing a directed edge.

The loop scenario validates items 1–2 before placing a single block and refuses invalid geometry.
Full planner integration (computing corners from an arbitrary route, junctions, S-curves) is
**NOT IMPLEMENTED**.
