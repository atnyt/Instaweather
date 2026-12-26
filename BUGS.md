# BUGS — severity-sorted tracker

Status values: OPEN / VERIFIED / DEFERRED. One approved item per turn (see PROJECT_RULES.md).

## P0 — Critical: Alert Reliability
- OPEN: Safe screen showing `Background test FAIL`, `Alarm test FAIL`, and `Server push test LATE / FAIL`. Needs diagnosis before any fix. Do not assume code bug vs container freeze vs stale test state; check current code and Asif's phone screenshot first.

## P1 — Functional Bugs
- OPEN: Calendar `::` overflow dropdown turning the screen behind it pure black when opened. Verify current code first.
- OPEN: Search screen `Chaitra Sankranti (hill districts)` badge showing `General` instead of `Regional`. Verify current code first.

## P2 — Deferred Visual Polish (do NOT start during P0/P1 work)
- DEFERRED: Replacing Calendar red holiday accent with soft Champagne Gold / amber. Only when Asif orders it.
- DEFERRED: Small visual tweaks (e.g. 13 Apr vs 14 Apr distinction, Forecast detail text alignment). Batch together when ordered.
