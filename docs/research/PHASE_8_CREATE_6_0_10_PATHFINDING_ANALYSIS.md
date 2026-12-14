# Phase 8 — Create 6.0.10 Pathfinding Analysis

## 1. Scope and method

This report explains the exact Create code path that produces
`Create startSchedule: no path` and the conditions under which a graph that is physically
connected is still not traversable.

Two evidence sources were used:

| Source | Detail |
|---|---|
| Create source tree | `mc1.21.1/dev` at commit `00685161e16db89abd16457a7fbbae28094186b1` (`mod_version = 6.0.11`), cloned locally |
| Installed runtime | `create-1.21.1-6.0.10.jar` on the dedicated server used for all gameplay evidence |

The inspected development branch is one patch ahead of the installed 6.0.10. Every rule below was
also **confirmed at runtime against 6.0.10** through project-side reflective diagnostics
(`scenario approach`), so the conclusions are version-verified for 6.0.10 rather than inferred from
a newer tree.

## 2. Call chain

```text
ScheduleRuntime.tick
  -> DestinationInstruction.start(runtime, level)
       -> Train.navigation.findPathTo(validStations, Double.MAX_VALUE)
            -> Navigation.search(...)            // forward and backward passes
                 -> TrackEdge.canTravelTo(next)  // per-joint gate
                 -> GlobalStation.canApproachFrom(node)
            -> Navigation.startNavigation(DiscoveredPath)
                 -> null -> ScheduleRuntime reports "no path"
```

A `null` result from `findPathTo` is the single cause of the observed failure. It can arise from
four independent conditions:

1. the train's graph or initial edge is missing;
2. no neighbour edge satisfies `canTravelTo` (a joint that is too sharp);
3. no station on the visited edges satisfies `canApproachFrom` (wrong station side);
4. the station list passed in is empty (destination name resolved to nothing).

This report establishes conditions 2 and 3 as the Phase 8 blockers, and condition 4 as a
non-issue for the verified scenarios.

## 3. Condition 2 — the joint gate (`TrackEdge.canTravelTo`)

`Navigation.search` expands a node only through edges that pass this test:

```java
List<Entry<TrackNode, TrackEdge>> validTargets = new ArrayList<>();
Map<TrackNode, TrackEdge> connectionsFrom = graph.getConnectionsFrom(node2);
for (Entry<TrackNode, TrackEdge> connection : connectionsFrom.entrySet()) {
    TrackNode newNode = connection.getKey();
    if (newNode == node1) continue;
    if (edge.canTravelTo(connection.getValue())) validTargets.add(connection);
}
if (validTargets.isEmpty()) continue;      // dead end for the search
```

```java
public boolean canTravelTo(TrackEdge other) {
    if (isInterDimensional() || other.isInterDimensional()) return true;
    Vec3 newDirection = other.getDirection(true);
    return getDirection(false).dot(newDirection) > 7 / 8f;
}

public Vec3 getDirection(boolean fromFirst) {
    return getPosition(null, fromFirst ? 0.25f : 1)
        .subtract(getPosition(null, fromFirst ? 0 : 0.75f))
        .normalize();
}
```

Key consequences:

- The comparison uses a **finite-difference chord over a quarter of each edge**, not the analytic
  tangent. For a true quarter-circle Bezier this chord is about 11.25° off the straight, so the dot
  product is `cos(11.25°) ≈ 0.98` and the joint passes.
- The acceptance threshold `7/8` corresponds to **≈ 29°**. A bare 90° joint (two straights meeting at
  a corner) scores `0` and is refused even though Graph adjacency exists.
- A curve whose start tangent points **back down the incoming straight** scores `≈ -0.98` and is
  refused. This is the exact failure mode of the original oval: the corner arc was placed so that
  its tangent at the joint was the reverse of travel.

### 3.1 Directed edges are never reused

```java
Set<TrackEdge> visited = new HashSet<>();
...
if (!visited.add(entry.edge)) continue;
```

`TrackGraph.connectNodes` creates **two distinct `TrackEdge` objects per connection**:

```java
TrackEdge edge  = new TrackEdge(node1, node2, turn, material);
TrackEdge edge2 = new TrackEdge(node2, node1, bezier ? turn.secondary() : null, material);
putConnection(node1, node2, edge);
putConnection(node2, node1, edge2);
```

Therefore a plan cannot rely on driving through the same track in the same direction twice, and a
loop must be completed before the search can revisit an edge. For a one-way train on a closed ring
this means the destination must lie **ahead** in the direction the train first travels; the search
cannot "turn around" by re-entering an edge it has already used.

## 4. Condition 3 — the station arrival gate

```java
// TrackEdgePoint
public boolean isPrimary(TrackNode node1) {
    return edgeLocation.getSecond().equals(node1.getLocation());
}
public double getLocationOn(TrackEdge edge) {
    return isPrimary(edge.node1) ? edge.getLength() - position : position;
}

// GlobalStation
public boolean canApproachFrom(TrackNode side) {
    return isPrimary(side) && !assembling;
}
```

`Navigation.search` accepts a destination station only when the train **leaves the station's edge
through `edgeLocation.getSecond()`**. It is not enough for the station to be on the graph, nor for
the train to pass its position.

`edgeLocation` is produced by `TrackGraphHelper.getGraphLocationAt`, which returns
`Couple.create(backNode, frontNode)` where `frontNode` lies in the `-axis` direction and
`axis = trackAxes.get(0) * targetDirection.getStep()`. `TrackTargetingBehaviour.createEdgePoint`
then applies:

```java
boolean reverseEdge = front || point instanceof SingleBlockEntityEdgePoint;
point.setLocation(reverseEdge ? loc.edge : loc.edge.swap(), ...);
```

Because `GlobalStation extends SingleBlockEntityEdgePoint`, a station **never swaps**, so:

> the station's approachable (`primary`) side is the end **opposite** the station marker's target
> direction, i.e. opposite the direction a train assembled at that station will face.

This is why the station's marker orientation and the train's actual travel direction must agree:
a destination can only be reached when the train exits the station edge in the primary direction.

### 4.1 Why re-targeting a station appeared to work but did not

```java
public T createEdgePoint() {
    ...
    if (migrationData == null || isClientSide)
        for (TrackGraph trackGraph : Create.RAILWAYS.sided(level).trackNetworks.values()) {
            T point = trackGraph.getPoint(edgePointType, id);
            if (point == null) continue;
            return point;                    // existing point returned unchanged
        }
```

Changing `targetDirection` and calling `createEdgePoint()` therefore returns the already registered
point and never runs `setLocation`. In the earlier Phase 8 attempts this made the "station direction"
diagnostic appear successful (the block NBT flipped to `TargetDirection: 1b` and `PrevAxis` updated)
while the graph still reported the old edge. Verified fix: relocate the existing point explicitly —

1. `graph.removePoint(type, id)` (detaches from both directed edges' `EdgeData`);
2. `point.setLocation(newEdge, newPosition)`;
3. `graph.addPoint(type, point)` (same instance, so name, package ports and reservations survive).

## 5. What the earlier graph diagnostic could not show

The node/adjacency report proved connectivity but not traversability. Both of the following were
observed with a fully connected single graph:

| Observation | Meaning |
|---|---|
| `16,16 -> 32,16 -> 40,16 -> 32,24 -> 32,32 -> 32,33`, one graph id, both stations on it | Connectivity only |
| joint `48,16 -> 64,16 -> 56,24` scored `dot = -0.980` | The pathfinder refuses this edge |
| destination `primary = 32,48` while the train arrived at `48,48` | `canApproachFrom` false |

The `scenario approach` diagnostic added in this attempt reproduces the exact two gates:
per-joint `getDirection` dot products and per-station `isPrimary`/`canApproachFrom`, plus directed
reachability from the train's real leading point.

## 6. Verified outcome

After the geometry and station fixes, the same dedicated server produced:

```text
Loop Source      edge=48,16 -> 32,16   primary=32,16
Loop Destination edge=32,48 -> 48,48   primary=48,48
reach: front 32,48>48,48: Loop Source=true | Loop Destination=true
train front=32,48>48,48 pos=12.5  back at 24,41 corner curve
dispatch status=IN_TRANSIT, navigationActive=true
```

The train physically travelled the ring, stopped at the destination (`POST_TRANSIT`), and delivered a
real Create package. No teleporting, no virtual trains, no force-loading.

## 7. Confidence

| Claim | Confidence |
|---|---|
| `canTravelTo` dot threshold `7/8` and quarter-chord sampling | Verified in source and matched by runtime behaviour |
| Directed edges are distinct and never reused | Verified in source |
| Station primary = `edgeLocation.getSecond()` = opposite target direction | Verified in source and reproduced at runtime |
| `createEdgePoint` returns an existing point (re-target no-op) | Verified in source and reproduced at runtime |
| A hairpin corner is the cause of the original `no path` | Verified by measured `-0.980` joint on the failing layout |
| Minimum workable curve radius | **Not established**; only radius 8 was validated by experiment |
