# PROJECT_RULES — permanent contract

Read this file BEFORE every future task in this repo.

## Feature Freeze: ON
- Zero new features.
- Zero unrequested refactors.
- Zero unrequested UI redesigns.
- App work only on Asif's exact code words "kaj koro", for that named batch only.

## Locked & Approved — NEVER touch unless explicitly ordered
- Home weather screen layout, dial/circle design, `L16°` fix, white/grey condition dots, `DEC 26` calendar icon style.
- Home Settings, Safe, and Test screens.
- Calendar Bangla Academy 2019 engine; Month/Year/Week/Day dynamic Bangla years (e.g. `1434` for 2027); live "Now" line + red leading dot on Day/Week.
- Weather APIs, `android/build.sh` keystore protection, `android/debug.keystore` (never commit or expose the keystore).
- Approved Salat design, premium Radar, Tomorrow detail, notification rule.

## One-Bug-Per-Turn Rule
Fix only ONE approved item (or one tiny tightly coupled bug) per turn. Do NOT bundle unrelated edits.

## Regression-Test Rule
Every bug fix MUST include a real automated unit/regression check, or a clear reproducible manual check if UI-only, so the bug cannot come back. If a test does not exist or cannot run automatically, label it `MISSING` or `MANUAL`. Never invent passing results.

## Token-Saving & Diff-Only Rule
Never run full-repo audits unless asked. Read ONLY this file and the specific file(s) needed for the active task. Batch small deferred items; do not re-audit unchanged areas.

## Proof Rule
NEVER say "Done" or "Fixed" without showing:
- (a) `git diff --stat` (or, while this workspace has no local `.git`, the exact list of changed files),
- (b) exact `file:line` with BEFORE / AFTER code,
- (c) actual build/test command output (`BUILD SUCCESSFUL` / test summary or exact error).
Separate what is built, what is inferred, and what is proven on Asif's phone. His phone screenshot is the deciding proof.

## Rollback Rule
If any fix introduces a regression or breaks a smoke path, STOP immediately and revert to the last good commit/tag instead of stacking hasty patches. Keep the previous APK available for rollback.

## Severity Triage
P0 alert reliability first, P1 functional next, P2 visual polish deferred and batched. See `BUGS.md`. Release paths: see `SMOKE_CHECK.md`.
