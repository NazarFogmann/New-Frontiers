# Phase 8 — P-Terminal Stage 1: the J1 turnout

## Question

Can a single Create 6.0.10 track block own **two** Bezier connections, so that the throat-and-balloon
terminal can have a three-way turnout at `J1`?

## Source findings

| Source | Finding |
|---|---|
| `TrackBlockEntity.addConnection(BezierConnection)` | `connections.put(connection.getKey(), connection)` — the map is keyed by the **other endpoint block position**, so curves to different endpoints coexist; only a curve to the *same* endpoint can overwrite |
| `TrackPlacement.tryConnect(...)` | calls `tte1.addConnection(info.curve)` and `tte2.addConnection(info.curve.secondary())` **unconditionally**; only the track-item cost accounting checks `containsKey` |
| `TrackBlockItem.select(LevelAccessor, BlockPos, Vec3, ItemStack)` | has **no guard** against an existing connection; it derives the departure axis from the block's nearest track axis and the supplied look vector |
| `TrackGraph.connectNodes(...)` | creates one directed `TrackEdge` per connection, so two curves produce two distinct edges from the junction |

Prediction: a three-way turnout is supported, provided the two curves target **different** blocks and
are placed with a departure direction compatible with the junction block's axis.

## Experiment

Dedicated server, Minecraft 1.21.1 / NeoForge 21.1.268 / Create 6.0.10, world `phase8_p10_turnout`.

| Element | Coordinate (relative to base `16,-60,96`) |
|---|---|
| Stem | `z = -6 … 0`, straight `shape=zo` |
| J1 | `(0,0)` |
| East curve | `J1 (0,0) → (8,8)`, departure `+z`, arrival `+x` |
| West curve | `J1 (0,0) → (-8,8)`, departure `+z`, arrival `-x` |
| East stub | `x = 8 … 12` at `z = 8`, `shape=xo` |
| West stub | `x = -12 … -8` at `z = 8`, `shape=xo` |
| Placement order | east curve, then west curve |

Command: `newfrontiers railway scenario turnout`.

## Result — PASS

```text
TURNOUT SCENARIO: turnout base=16,-60,96  eastPlaced=true  westPlaced=true  j1BezierConnections=2
```

No `Create curve rejected`, no selection failure, no load failure.

Create graph around the turnout:

```text
node 16,96  (junction block):  -> 16,97 (curve start)   dot=1.000 ok
                               -> 16,90 (stem south)    dot=1.000 ok
node 16,97  (shared curve start):
    stem -> east branch 16,97 -> 24,104   dot=0.980 ok
    stem -> west branch 16,97 -> 9,104    dot=0.980 ok
    east branch -> west branch            dot=-0.922 BLOCKED
    west branch -> east branch            dot=-0.922 BLOCKED
    branch -> curve start -> stem         dot=0.980 ok
```

Interpretation:

1. Both connections are stored on the junction block (`j1BezierConnections=2`); neither overwrote the
   other.
2. Both appear as distinct directed edges in the Create graph (two branch ends `24,104` and `9,104`).
3. A train arriving on the stem can take **either** branch (`0.980`).
4. A train arriving on one branch **cannot** switch to the other at the junction (`-0.922`), which is
   exactly the behaviour the terminal needs: the balloon and the throat cannot be confused with each
   other.
5. Placement order (east first, then west) worked; the second selection reused the same junction
   block without being blocked.

## Consequences for the terminal

`J1` is solved. The remaining work is geometric, not structural:

- Place the **chord** and the **balloon** as the two curves from `J1` (both depart `+z`, giving
  `0.980` at the stem joint).
- Rejoin them at `J2`, where the balloon must arrive within 29° of the chord's outbound direction.
- Use `RailwayCurveGeometry.cornerEnd(start, incoming, radius, left)` to compute every corner before
  placement, so each joint is tangent-continuous by construction.

## Stages 2–4

**NOT COMPLETE.** The full throat-and-balloon terminal, its station on the balloon, the traversal gate
against the physical route, and the dedicated-server train traversal were not built in this
increment. The next concrete experiment is to place the chord (`J1 → J2`) and the first balloon
segment (`J1 → cornerEnd(...)`) with the same two-curve pattern and re-run
`scenario approach` to confirm every joint before adding the station.

Evidence: `phase8_p10_turnout_server.log`, `phase8_p10_turnout_summary.log`,
`phase8_p10_turnout_approach.log`, `phase8_p10_turnout_graph.log`.
