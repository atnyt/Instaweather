// v4.95 phase5 pure regression: watchdog dead-token marker
// (no lat/lon) must never crash place readers.
import * as w from '../server-push/worker/src/index.js';
let fails = 0;
const ok = (c, n) => { console.log((c ? 'PASS ' : 'FAIL ') + n); if (!c) fails++; };
const marker = { token: null, tokenDeadHash: 'x', tokenDeadOnly: true, at: 1 };
const m = w.syncLatLonPure(marker, null, null);
ok(Number.isFinite(m.lat) && Number.isFinite(m.lon) && !m.synced,
  'marker lat/lon defaults, no crash v4.95');
const e = w.syncLatLonPure(marker, '23.5', '90.5');
ok(e.lat === 23.5 && e.lon === 90.5 && !e.synced,
  'marker uses env place v4.95');
const s = w.syncLatLonPure({ lat: 23.5422, lon: 90.5305 }, null, null);
ok(s.lat === 23.5422 && s.synced, 'synced place kept v4.95');
const bad = w.syncLatLonPure({ lat: 'x', lon: 999 }, null, null);
ok(Number.isFinite(bad.lat) && !bad.synced, 'corrupt lat/lon defaults v4.95');
console.log(fails ? 'PHASE5_PURE_FAILED ' + fails : 'PHASE5_PURE_OK');
process.exit(fails ? 1 : 0);
