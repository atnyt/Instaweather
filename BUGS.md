# BUGS — severity-sorted tracker

Status values: OPEN / VERIFIED / DEFERRED. One approved item per turn (see PROJECT_RULES.md).

## P0 — Critical: Alert Reliability
- VERIFIED (26 Dec 2026): `BgTest` / `AlarmTest` stale lockout fixed in `12d0730`, published in `v5.03` / `ad9cb06`. Old 10:37 PM / 01:08 PM timestamps replaced in live runs on Asif's phone.
- KNOWN OS LIMIT: `remove + screen off` failures (process kill / 129s heartbeat gap, dropped alarm, 75s wake-delayed push) and companion-tray `push_test` silence/invisibility are HarmonyOS 7 Chinese-ROM container limits. Won't fix in Android code; revisit only with native HarmonyOS Push.
- SKIPPED / NOT NEEDED: `alerts_v2` channel. Real server alerts route via `PushReceiver.java:1756-1758` -> `PendingAlerts` -> `WeatherEngine.notifyAlertSev` with `DirectSound`, while `push_test` (`PushReceiver.java:1470-1482`) only records delay and relies on the server companion tray track.

## P1 — Functional Bugs
- OPEN: Calendar `::` overflow dropdown turning the screen behind it pure black when opened. Verify current code first.
- OPEN: Search screen `Chaitra Sankranti (hill districts)` badge showing `General` instead of `Regional`. Verify current code first.

## P2 — Deferred Visual Polish (do NOT start during P0/P1 work)
- DEFERRED: Replacing Calendar red holiday accent with soft Champagne Gold / amber. Only when Asif orders it.
- DEFERRED: Small visual tweaks (e.g. 13 Apr vs 14 Apr distinction, Forecast detail text alignment). Batch together when ordered.
