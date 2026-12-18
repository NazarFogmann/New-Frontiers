# Generation 3.0 Runtime Validation

Tested source commit: `59faa6b` plus follow-up receipt/unlock patch (final commit recorded in final report).

## Fresh isolated GameTestServer

- **79/79 required GameTests passed** in isolated worktree `g30-liq-gt1`.
- Dedicated new GameTests (`SettlementLiquidationGameTests`):
  1. Deletion/destruction materializes 2000 iron + 30 bread (stack splitting, multiple tagged chests) exactly once, preserves a player-owned center chest, skips center obstruction, finalizes with empty locked ledger, and repeated destruction does not duplicate.
  2. Rollback of journal progress after chest population with non-empty locked ledger restored: recovery verifies existing named chest contents, closes ledger, finalizes without duplicating.
  3. Untagged unrelated player chest at a reserved destination causes `RECOVERY_REQUIRED`, preserves player chest and snapshot.

## Dedicated disposable server scenario

Evidence directory: `docs/evidence/generation_3_0_liquidation/`
- `dedicated_run1.log.txt`, `dedicated_restart1.log.txt`, `dedicated_restart2.log.txt`, `dedicated_restart2_verify.txt`.
- Disposable server worktree world (not production). Scenario prepared real Create stations/train; settlement `78985e6f-2dab-4d0d-9641-2a46af0d4889`; NPC created; virtual stock added: iron 10000, bread 30; normal consumption reduced bread to 28 before destruction.
- `newfrontiers lifecycle force-extinct` produced DESTROYED lifecycle and liquidation record `SNAPSHOT_SAVED` 0/6 batches, snapshot `{iron_ingot=10000, bread=28}`, checksum `51b95b42cc93b95a1f1edc6f25fec22eb10a2fa2a04ac89326026caad8e235a2`.
- Stop and restart: partial progress `MATERIALIZING 4/6` materialized; `liquidation verify` reported 4 tagged chests, actual `{iron_ingot=6848, bread=28}`.
- Intermediate 0/6 and 4/6 outputs were captured from RCON console during the run (recorded in `runtime_console_observations.txt`); committed raw server logs contain lifecycle events, and `dedicated_restart2_verify.txt` contains the final committed verify output.
- After second scheduler pass: `FINALIZED 6/6`; `verify` reported 6 tagged chests actual `{iron_ingot=10000, bread=28}` == snapshot, match=true; `stock list` empty.
- Second stop/restart: `FINALIZED 6/6`, verify match=true, stock empty — no duplicate items.

## Not verified / limitations

- No real Minecraft client screenshots or GUI automation were captured; no multiplayer verification for Gen 3.0 state.
- No 30-minute scale/soak run for Gen 3.0.
- No automated process-kill injection during the sub-save window; restart test used graceful stop between persisted snapshot and resumed materialization. Cross-store ambiguity in the sub-window is handled by `RECOVERY_REQUIRED` rather than guessed recovery.
- Development construction execution remains unverified/outstanding.
