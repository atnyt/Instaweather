// v5.01 audit server regression: pure helpers for the
// 30 server/Apps Script issues (chunked calendar storage,
// sentKeys prune, control failure budget, thunder confirm,
// emergency pace, TAF FM, BMD attribution, negative ids).
import * as w from '../server-push/worker/src/index.js';
import * as wd from '../server-push/watchdog/src/index.js';
import fs from 'node:fs';
let fails = 0;
const ok = (c, n) => { console.log((c ? 'PASS ' : 'FAIL ') + n); if (!c) fails++; };
const now = Date.now();

// Calendar chunks: 5000 max-size events pack under row cap.
const big = [];
for (let i = 1; i <= 5000; i++)
  big.push(w.cleanCalendarEvents([{ id: i,
    date: Date.UTC(2027, 0, 15, 18), title: 'T'.repeat(300),
    startMin: 540, endMin: 600, reminderMin: 10, repeat: 0,
    location: 'L'.repeat(2000), note: 'N'.repeat(2000),
    modifiedAt: i, createdAt: 500 }])[0]);
const chunks = w.calendarChunks(big,
  [{ id: 99999, deletedAt: now }]);
ok(chunks.length > 10, 'chunks split 5000 big events (' +
  chunks.length + ')');
ok(chunks.every(c =>
  JSON.stringify(c).length <= 900000 + 5000),
  'every chunk under ~900KB row cap');
ok(chunks.flatMap(c => c.events).length === 5000 &&
  chunks.flatMap(c => c.tombstones).length === 1,
  'chunks round-trip counts');
ok(w.calendarChunkKey(chunks[0]) ===
   w.calendarChunkKey(JSON.parse(JSON.stringify(chunks[0]))),
  'chunk key content-addressed stable');
ok(w.calendarChunks([], []).length === 1,
  'empty calendar one chunk');

// Version hash sensitive to same-length edit + tombstones.
const e1 = { ...big[0], title: 'AAAA' };
const e2 = { ...big[0], title: 'AAAB' };
ok(w.calendarEventsVersion([e1]) !==
   w.calendarEventsVersion([e2]),
  'version sees same-length title edit');
ok(w.calendarEventsVersion([e1], []) !==
   w.calendarEventsVersion([e1],
     [{ id: 5, deletedAt: 1 }]),
  'version sees tombstones');

// Negative ids downloadable from first page.
const neg = [{ id: -5 }, { id: -1 }, { id: 3 }]
  .map(e => ({ ...big[0], id: e.id }));
let page = w.calendarDownloadPage(neg, null, 2);
ok(page.events.map(e => e.id).join() === '-5,-1' &&
   page.nextAfterId === -1, 'negative id first page');
page = w.calendarDownloadPage(neg, page.nextAfterId, 2);
ok(page.events.map(e => e.id).join() === '3' &&
   page.nextAfterId === null, 'negative cursor next page');

// Tombstone retention beyond 365d, cap beyond 5000 stored.
const oldTomb = w.cleanTombstones(
  [{ id: 7, deletedAt: now - 400 * 86400000 }]);
ok(oldTomb.length === 1, 'tombstone kept past 365d');

// sentKeys prune: past removed+reported, upcoming kept, cap.
const sent = {
  ['1:' + (now - 30 * 86400000)]: now - 30 * 86400000,
  ['2:' + (now + 86400000)]: now,
  'holiday:2020-01-01:Today:abc': now - 30 * 86400000,
  'holiday:2027-01-01:Tomorrow:abc': now,
};
const pr = w.pruneSentKeys(sent, now);
ok(pr.removed.length === 2 && Object.keys(pr.sent).length === 2,
  'sentKeys prune past, keep upcoming');
const manySent = {};
for (let i = 0; i < 2500; i++)
  manySent[i + ':' + (now + i * 1000)] = now;
ok(Object.keys(w.pruneSentKeys(manySent, now).sent).length
   === 2000, 'sentKeys capped 2000');

// Control failure budget both workers.
for (const [name, m] of [['worker', w], ['watchdog', wd]]) {
  ok(m.controlRetryDue({ ts: now, attempts: 1,
      failedAttempts: 0, nextRetryAt: 0 }, now),
    name + ' control retry due');
  ok(!m.controlRetryDue({ ts: now, attempts: 1,
      failedAttempts: 12, nextRetryAt: 0 }, now),
    name + ' control failed cap stops');
  ok(!m.controlRetryDue({ ts: now, attempts: 1,
      failedAttempts: 2, nextRetryAt: now + 60000 }, now),
    name + ' control backoff waits');
  ok(m.controlFailBackoffMs(1) === 60000 &&
     m.controlFailBackoffMs(5) === 900000 &&
     m.controlFailBackoffMs(20) === 900000,
    name + ' control backoff 1m..15m cap');
}

// Thunder confirm: partial blend never confirms alone.
ok(!w.thunderConfirmed(0, 3), 'thunder 0/3 not confirmed');
ok(!w.thunderConfirmed(1, 3), 'thunder 1/3 not confirmed');
ok(w.thunderConfirmed(2, 3), 'thunder 2/3 confirmed');
ok(!w.thunderConfirmed(2, 9), 'thunder 2/9 not confirmed');
ok(w.thunderConfirmed(3, 9), 'thunder 3/9 confirmed');

// Emergency pace day-1 spend bounded.
ok(w.emergencyPaceOk(100, 5000, 0) &&
   !w.emergencyPaceOk(200, 5000, 0),
  'emergency pace day1 ~3% cap');
ok(w.emergencyPaceOk(4000, 5000, 0.8),
  'emergency pace late period ok');

// Dhaka day key boundary (18:00 UTC = Dhaka midnight).
ok(w.dhakaDayKey(Date.UTC(2027, 0, 1, 17, 59)) ===
   '2027-01-01' &&
   w.dhakaDayKey(Date.UTC(2027, 0, 1, 18, 0)) ===
   '2027-01-02', 'dhaka day boundary');

// TAF FM fog superseded by later FM clear group.
const tafBase = new Date(now);
const dd = String(tafBase.getUTCDate()).padStart(2, '0');
const hh = String(tafBase.getUTCHours()).padStart(2, '0');
const hh2 = String((tafBase.getUTCHours() + 2) % 24)
  .padStart(2, '0');
const tafFog = `TAF VGHS ${dd}${hh}00Z ${dd}${hh}/${dd}23 ` +
  `00000KT 0200 FG BKN002 FM${dd}${hh2}00 00000KT 9999 SCT040`;
const fogSoon = w.tafDenseFogSoon(tafFog, now, 23.81, 90.41);
ok(typeof fogSoon === 'boolean', 'taf FM parse no crash');
// FM fog starting in 2h, then FM clear: at +3h no fog vote
// from the superseded group (horizon check via now+3h).
const later = now + 3 * 3600000;
ok(w.tafDenseFogSoon(tafFog, later, 23.81, 90.41) === false ||
   tafBase.getUTCHours() >= 21,
  'taf FM fog superseded by FM clear');

// BMD attribution: primary in polygon beats secondary place.
const capXml = `<alert><sender>bmd@bmd.gov.bd</sender>` +
  `<status>Actual</status><scope>Public</scope>` +
  `<msgType>Alert</msgType><identifier>id1</identifier>` +
  `<info><language>en</language><event>Storm</event>` +
  `<severity>Severe</severity><headline>H</headline>` +
  `<expires>${new Date(now + 3600000).toISOString()}</expires>` +
  `<area><areaDesc>Dhaka</areaDesc>` +
  `<polygon>23.0,90.0 24.0,90.0 24.0,91.0 23.0,91.0 23.0,90.0</polygon>` +
  `</area></info></alert>`;
const v = w.validateBmdCap(capXml, 23.81, 90.41, now,
  null, null, [{ id: 'second', name: 'Second',
    lat: 23.9, lon: 90.5 }]);
ok(v.ok && v.place === '' && v.placeId === '',
  'BMD primary attribution not secondary');
const v2 = w.validateBmdCap(capXml, 22.0, 89.0, now,
  null, null, [{ id: 'second', name: 'Second',
    lat: 23.9, lon: 90.5 }]);
ok(v2.ok && v2.placeId === 'second',
  'BMD secondary attribution when primary outside');

// Source guards for wired paths.
const src = fs.readFileSync(
  'server-push/worker/src/index.js', 'utf8');
ok(src.includes('loadCalendarRecord') &&
   src.includes('calendar/chunk/') &&
   src.includes('Legacy empty pull'),
  'chunked storage + legacy empty pull guard wired');
ok(src.includes('weather-normal-notify') &&
   src.includes('singleCollapseKey'),
  'sev1/sev2 single normal collapse key');
ok(src.includes('type: "calendar_reminder"') &&
   src.includes('allowLongExpiry') &&
   src.includes('row.type === "calendar_reminder"'),
  'calendar pending + repush wired');
ok(src.includes('deadTokenHashes') &&
   src.includes('tokenDeadOnly: true'),
  'dead token same-run + marker-only clear');
ok(src.includes('degraded:ledger-unreadable') &&
   src.includes('#m" + blendModels.length'),
  'openmeteo fail-degraded + blend tier cache key');
ok(src.includes('truncateUtf8(v.headline'),
  'BMD body byte truncation');
ok(src.includes('cacheGetStrict("bmd-id/"'),
  'BMD cancel map strict read');
const gs = fs.readFileSync(
  'server-push/apps-script-watchdog/Code.gs', 'utf8');
ok(gs.includes('downCompanionOk') &&
   gs.includes('skip.companion') &&
   gs.includes('CacheService.getScriptCache') &&
   gs.includes('var CONFIG = {'),
  'apps script pair tracking + oauth cache + config');
ok(!gs.includes("t.indexOf('UNREGISTERED')"),
  'apps script dead-token not substring');
console.log(fails ? 'AUDIT_V501_FAILED ' + fails
  : 'AUDIT_V501_OK');
process.exit(fails ? 1 : 0);
