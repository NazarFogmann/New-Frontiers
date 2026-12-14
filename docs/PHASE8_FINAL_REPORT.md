# Phase 8 Final Report — Finalization Attempt 4

## A. Status

# **PARTIALLY COMPLETE**

Newly verified in this increment:

- bounded automatic station-site surveying with persisted candidates, scoring and rejection reasons;
- physical construction and Create registration of a surveyed station;
- a versioned, data-driven rolling-stock catalog with a bundled JSON source of truth;
- a physically assembled three-carriage catalog composition (locomotive + boxcar + tanker);
- detection and preservation of a real Create schedule changed outside New Frontiers;
- schema 10 with a `railwayStationSurveys` store and a 9 → 10 migration;
- real train traversal over the constructed short bridge and through the constructed tunnel in the
  physical delivery GameTest.

Remaining central requirements that are **not implemented or not verified**:

- dedicated-server manual end-to-end delivery by a player;
- restart during real transit;
- automatic curved multi-segment route planning and construction.

`phase-8-final` is therefore **not created**.

## B. Repository and preservation

| Item | Value |
|---|---|
| Starting HEAD | `9b28fb1330debc9917ce3e1a02a4833d66f01bd6` |
| Branch | `main` |
| Final HEAD | recorded in the final response after commit |
| Working tree | clean after commit |
| New tag | `phase-8-partial-4` (annotated) |
| Existing tags | `phase-8-partial`, `phase-8-partial-2`, `phase-8-partial-3` and Phase 0–7 untouched |

## C. Automatic station surveying

`RailwayStationSurveyService` generates a bounded candidate set along an existing segment on both
perpendicular sides (radius 1–64, at most 128 candidates). Each candidate checks:

- loaded chunks;
- a real `create:track` at the approach;
- a real Create track graph;
- replaceable station and port space with no block entities;
- terrain level with the rail.

Candidates carry a deterministic score, feasibility, rejection reason, terrain height and distance.
The selected feasible index, planner version and built association are persisted in schema 10.

Commands: `railway station survey`, `survey-build`, `survey-list`, `survey-inspect`.

Required GameTest `automaticStationSurveyBuildsRegisteredStation` generated a site, built a real
station, and verified Create registration plus persistence.

## D. Rolling-stock catalog

`RailwayRollingStockCatalog` reads
`src/main/resources/data/newfrontiers/railway/rolling_stock.json` and validates:

- canonical unique ids;
- bounded carriage lengths, gaps, heights and block counts;
- no two blocks at one position;
- at least one Super Glue span per carriage;
- exactly one locomotive per train, first in the composition, with a Blaze Burner conductor;
- every referenced carriage exists.

The default remains the original single locomotive. `standard_freight` composes locomotive + boxcar
+ tanker. Preset states are authored east-west and rotated for north-south track.

`RailwayRollingStockGameTests.catalogCompositionAssemblesThreeRealCarriages` places the 18 preset
blocks, glues each carriage, assembles through Create and verifies three carriages and a conductor.

## E. Live player schedule modification

The same required GameTest installs a New Frontiers destination, then changes the live Create schedule
through Create's schedule machinery to a different station. `RailwayTrainService.validate` detects the
external change, marks the train `UNAVAILABLE`, and leaves the player's schedule untouched.

Evidence:

```text
PLAYER SCHEDULE: installed={...Text:"Catalog Destination"...}
player={...Text:"Catalog Source"...}
status=UNAVAILABLE message=schedule changed outside New Frontiers preserved=true
```

## F. Bridge and tunnel traversal

`RailwayPhysicalDeliveryGameTests.assembleRealCreateTrain` builds a real line with:

- a bridge span at x=7..8 (floor removed, stone-brick deck);
- a tunnel cross-section at x=17..19 (stone roof/walls, cleared clearance).

The two-carriage train travels from x=0 to x=20, so it physically crosses the bridge and passes through
the tunnel before the destination package is verified. This is traversal evidence, not a separate
simulation.

## G. Dedicated-server delivery and restart

**NOT VERIFIED.** Artificial dedicated-server harnesses were attempted with real blocks, a real
station, real station assembly and a real client keeping chunks ticking. Create derailed or failed to
attach the train in the artificial floating setup, so the attempt was removed and is **not** claimed as
evidence. A manual player delivery and a genuine restart during live transit remain open.

## H. Curved multi-segment routes

The Bezier placement primitive remains verified (`RailwayCurveGameTests`). The planner/builder still do
not decompose a planned route into straight/curve/bridge/tunnel segments or drive the construction
cursor through them. Automatic curved multi-segment construction remains open.

## I. Testing

| Category | Result |
|---|---|
| Unit tests | **323, 0 failures** |
| Required GameTests | **36/36 passed** |
| Station survey GameTest | **PASS** |
| Catalog three-carriage GameTest | **PASS** |
| External schedule change GameTest | **PASS** |
| Curve GameTest | **PASS** |
| Multi-carriage delivery GameTest | **PASS** |
| Bridge/tunnel traversal | **PASS** (delivery route) |
| Full build | **PASS** |
| Schema 10 migration tests | **PASS** |
| Clean clone | recorded in final response |

## J. Remaining limitations

- No dedicated-server manual player delivery.
- No restart-during-transit evidence.
- No automatic curved multi-segment route planning/construction.
- Built-in presets are validated and one three-carriage composition is physically tested; additional
  preset variants are not.
- NPC crews remain administrative/visible identities rather than block-carrying pathfinding workers.
- Create reflection remains version-pinned to 6.0.10.

## K. Release

- Final HEAD/tag/bundle metadata is recorded in the final response because the bundle hash is computed
  after the final commit.
- `phase-8-partial-4` is the new preservation tag.
- Bundle path: `E:\New Frontiers Backups\phase8\newfrontiers-phase8-partial4.bundle`.
- Clean-clone build, tests, GameTests and `git fsck` are reported in the final response.

## Next step

Phase 8 remains open. Remaining work: a genuine dedicated-server manual delivery, restart during real
transit, and automatic curved multi-segment construction. **Phase 9 must not begin.**
