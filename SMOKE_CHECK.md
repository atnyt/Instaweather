# SMOKE_CHECK — 5 critical release paths

Honest status as of 2026-12-26. Existing automated checks in this repo: `tests/selfcheck.sh` + `tests/SelfCheck.java` (logic self-checks), `tests/audit-server-data-test.mjs`, `tests/audit-server-v501-test.mjs`, calendar/phase pure tests. None of these drive the real phone UI or prove screen-off delivery.

1. Alert arrives (including screen-off/background)
   - Status: MANUAL. Automated proof: MISSING (container freeze cannot be proven from code).
   - Manual steps: send test alert from Safe/Test screen; check Self-test sent/received/shown times; repeat screen-off and after removing from recents; screenshot is deciding proof.

2. Stop button silences alert
   - Status: MANUAL. Automated UI proof: MISSING.
   - Manual steps: trigger emergency test, tap Stop, confirm sound and vibration stop and monitoring stays on.

3. Radar opens
   - Status: MANUAL. Automated UI proof: MISSING.
   - Manual steps: open Radar, confirm frames load, timeline scrub, Play/Pause, zoom labels readable, no overlap.

4. Salat time stays accurate
   - Status: MANUAL (logic partly covered by SelfCheck where present; verify before claiming).
   - Manual steps: compare app Salat times with a trusted local source for Munshiganj on the same date; screenshot.

5. Server backup runs
   - Status: MANUAL + partial AUTO. Server logic tests exist (`tests/audit-server-*.mjs`); phone takeover proof is MANUAL.
   - Manual steps: simulate server down/up from Safe screen; confirm backup starts, hands back on recovery, no duplicate alerts. (Simulate proof passed 2026-12-24; re-verify after any server change.)
