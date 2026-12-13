# Phase 8 — Test Plan and Results

**Date:** 2026-12-14
**Environment:** Minecraft 1.21.1, NeoForge 21.1.268, Java 21, Create 6.0.10,
Superb Warfare 0.8.9.2, Kotlin for Forge 5.13.0, Windows.

Labels: **PASS**, **FAIL**, **BLOCKED**, **NOT VERIFIED**, **NOT IMPLEMENTED**.

## Unit tests

Command: `gradlew.bat cleanTest test --rerun-tasks --no-build-cache --console=plain`

**294 tests, 0 failures.**

| Suite | Result |
|---|---|
| Existing Phase 0–7 suites | PASS |
| `RailwayDomainTest` | PASS |
| `RailwayTrainServiceTest` | PASS |
| `RailwayStationRouteTest` | PASS |
| `NewFrontiersWorldDataTest` railway round-trip | PASS |
| `NewFrontiersWorldDataMigrationTest` schema 7 → 8 | PASS |

## GameTests

Command: `gradlew.bat runGameTestServer`

**29/29 required GameTests passed.**

| Test | Result |
|---|---|
| Existing Phase 4 construction tests | PASS |
| Existing Phase 5 diplomacy tests | PASS |
| Existing Phase 6 logistics tests | PASS |
| Existing Phase 7 infrastructure tests | PASS |
| `createRailwayBridgeIsAvailableAndDiscoverable` | PASS |
| `unknownCreateStationIsRejected` | PASS |
| `physicalContainerStagingAndVerifiedDelivery` (fake adapter, real chest) | PASS |

The fake-adapter GameTest is not real Create train evidence; it validates the physical container
extraction and state-machine boundary only.

## Dedicated server

Command: `gradlew.bat runServer` with mandatory dependencies.

Evidence: `docs/evidence/phase8_server.log`, `phase8_railway_runtime.log`.

| Criterion | Result |
|---|---|
| Startup | PASS |
| Schema 7 → 8 migration | PASS |
| Railway service loads with Create 6.0.10 | PASS |
| Real Create train discovery | PASS — zero trains in test world |
| Real Create station discovery | PASS — zero stations in test world |
| Unknown train registration rejected | PASS |
| Unknown station association rejected | PASS |
| Route rejects missing station associations | PASS |
| Infrastructure records preserved | PASS |
| Construction/farms preserved | PASS |
| Diplomacy preserved | PASS |

## Client

| Criterion | Result | Evidence |
|---|---|---|
| Schema 7 → 8 migration | PASS | `phase8_client.log` |
| Client migration backup | PASS | client log |
| Schema 8 load | PASS | `phase8_client_current.log` |
| Phase 7 data preserved | PASS | client log |
| Railway service loads | PASS | client log |
| Mandatory dependencies detected | PASS | client logs |
| Visual inspection | NOT APPLICABLE | log-based only |

## Mandatory real gameplay scenario

| Requirement | Result |
|---|---|
| Real Create source station | NOT VERIFIED — no station exists in the test world |
| Real Create destination station | NOT VERIFIED |
| Real connected track | NOT VERIFIED |
| Real assembled Create train | NOT VERIFIED |
| Real Create schedule execution | NOT VERIFIED |
| Physical cargo loaded by Create mail transfer | NOT VERIFIED |
| Real train movement | NOT VERIFIED |
| Physical destination package/inventory | NOT VERIFIED (fake adapter GameTest only) |
| End-to-end real delivery | **NOT VERIFIED** |

**Blocker:** The existing test world has no player-built Create track, station, assembled train, or
package ports. The repository has no supported command or world fixture that creates a genuine
assembled Create train; Phase 8 deliberately does not implement automatic track/station/train
construction. Mocking a train or writing a Create train object without a real assembled contraption
would violate the phase's central acceptance rule, so it was not done.

## Not implemented / not verified

- Automatic Create track/station/train construction.
- A real end-to-end train cargo delivery in this environment.
- Long-duration train/schedule soak tests.
- Server restart during actual transit.
- Player-modified schedule integration in a live game.
- Real Create package-port transfer at a player-built station.
- NPC conductor or visible railway workers.
