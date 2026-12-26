// Audit items 9/29/30/34/38 pure server checks.
import * as w from '../server-push/worker/src/index.js';
import * as wd from '../server-push/watchdog/src/index.js';
import fs from 'node:fs';
let fails = 0;
const ok = (c, n) => { console.log((c ? 'PASS ' : 'FAIL ') + n); if (!c) fails++; };
const now = Date.now();
const ev = (id, extra = {}) => w.cleanCalendarEvents([{ id,
  date: Date.UTC(2027, 0, 15, 18), title: 'T'.repeat(300),
  startMin: 540, endMin: 600, reminderMin: 10, repeat: 0,
  location: 'L'.repeat(2000), note: 'N'.repeat(2000),
  modifiedAt: 1000, createdAt: 500, ...extra }])[0];

// 9/29 caps aligned with phone: 300/2000/2000 kept whole.
const full = ev(1);
ok(full.title.length === 300 && full.location.length === 2000 &&
   full.note.length === 2000, 'title/location/note caps 300/2000/2000');
// createdAt preserved; future createdAt/modifiedAt clamp.
ok(full.createdAt === 500, 'createdAt preserved');
const fut = ev(2, { createdAt: now + 3600000, modifiedAt: now + 3600000 });
ok(fut.createdAt <= Date.now() && fut.modifiedAt <= Date.now() &&
   fut.createdAt < now + 3600000, 'future ts clamped');
// Canonical excludes volatile: createdAt/date diff = same event.
const a = ev(3), b = { ...a, createdAt: 999, date: 123, alarmCode: 7 };
ok(w.canonicalCalendarEvent(a) === w.canonicalCalendarEvent(b),
  'canonical excludes volatile fields');
// Truncated copy never wins tie at equal modifiedAt.
const trunc = { ...a, title: 'T'.repeat(120), location: '', note: '' };
let m = w.mergeCalendarSets([trunc], [], 1000, [a], [], 1000);
ok(m.events[0].title.length === 300, 'full beats truncated (b)');
m = w.mergeCalendarSets([a], [], 1000, [trunc], [], 1000);
ok(m.events[0].title.length === 300, 'full beats truncated (a)');
// Earliest createdAt survives merge (restore, no burst).
m = w.mergeCalendarSets([ev(4, { createdAt: 100 })], [], 1000,
  [ev(4, { createdAt: 900, title: 'New' })], [], 1000);
ok(m.events[0].createdAt === 100, 'earliest createdAt kept');
// 29 merged over cap trims deterministically to 5000.
const many = [];
for (let i = 1; i <= 5001; i++)
  many.push({ ...ev(i), modifiedAt: i });
m = w.mergeCalendarSets(many.slice(0, 3000), [], 1,
  many.slice(3000), [], 1);
ok(m.events.length === 5000 && !m.events.some(e => e.id === 1),
  'merged cap 5000 deterministic trim');
// 34 dead-token marker expires after 7 days, both workers.
const deadSync = { token: null, tokenDeadAt: now - 8 * 86400000,
  tokenDeadHash: w.tokenHashPure('tok-12345678901234567890') };
ok(!w.tokenDeadActive(deadSync, now) &&
   w.syncToken({ DEVICE_TOKEN: 'tok-12345678901234567890' }, deadSync)
     === 'tok-12345678901234567890', 'worker dead marker expires');
ok(!wd.tokenDeadActive(deadSync, now) &&
   wd.syncToken({ DEVICE_TOKEN: 'tok-12345678901234567890' }, deadSync)
     === 'tok-12345678901234567890', 'watchdog dead marker expires');
const freshDead = { ...deadSync, tokenDeadAt: now - 3600000 };
ok(w.tokenDeadActive(freshDead, now) &&
   w.syncToken({ DEVICE_TOKEN: 'tok-12345678901234567890' }, freshDead)
     === null, 'fresh dead marker still blocks');
// Source-level guards for non-pure paths.
const src = fs.readFileSync('server-push/worker/src/index.js', 'utf8');
ok(src.includes('pct >= 0.7') && src.includes('pct / frac > 1.2'),
  'quota pace 0.7/1.2');
ok((src.match(/delivered && keptPending/g) || []).length >= 2,
  'dedupe burn AND both places');
ok(src.includes('priorityBudgetOk(4)') &&
   src.includes('degraded:skipped-budget'),
  'route/lightning priority budget + degraded visibility');
ok(!src.includes('updatedAt in future'), 'future updatedAt clamped not rejected');
const wdSrc = fs.readFileSync('server-push/watchdog/src/index.js', 'utf8');
ok(wdSrc.includes('const transitionDelivered = !!result.alerted;'),
  'watchdog capped control not delivered');
const bd = fs.readFileSync(
  'android/src/com/asif/abohawa/BdCalendar.java', 'utf8');
ok(bd.includes('postCalendarChunk') && bd.includes('"413".equals'),
  'phone chunked sync + 413 split');
ok(bd.includes('30*86400000L') && bd.includes('catchUps>=5'),
  'phone shown retention 30d + catch-up cap');
// 3 first occurrence: monthly/yearly k=0 must not be skipped;
// daily/weekly first occurrence likewise.
const occEv = (repeat, dateKey) => ({ repeat, dateKey,
  tz: 'Asia/Dhaka', startMin: 540 });
const jan15 = w.zonedToUtc('2027-01-15', 540, 'Asia/Dhaka');
for (const rep of [1, 2, 3, 4])
  ok(w.calOccurrence(occEv(rep, '2027-01-15'),
      jan15 - 86400000) === jan15,
    'first occurrence repeat=' + rep);
ok(w.calOccurrence(occEv(3, '2027-01-15'), jan15) === jan15,
  'monthly first occurrence exact start');
ok(w.calOccurrence(occEv(4, '2027-01-15'), jan15 + 1) ===
  w.zonedToUtc('2028-01-15', 540, 'Asia/Dhaka'),
  'yearly second occurrence');
ok(w.calOccurrence(occEv(3, '2027-01-31'),
    w.zonedToUtc('2027-02-01', 0, 'Asia/Dhaka')) ===
  w.zonedToUtc('2027-02-28', 540, 'Asia/Dhaka'),
  'monthly clamp Jan31->Feb28');
ok(w.calOccurrence(occEv(4, '2028-02-29'),
    w.zonedToUtc('2028-03-01', 0, 'Asia/Dhaka')) ===
  w.zonedToUtc('2029-02-28', 540, 'Asia/Dhaka'),
  'yearly clamp Feb29->Feb28');
// 18 tokenDeadAt missing/future expires (both workers).
for (const [name, mod] of [['worker', w], ['watchdog', wd]]) {
  const base = { token: null,
    tokenDeadHash: mod.tokenHashPure('tok-12345678901234567890') };
  ok(!mod.tokenDeadActive(base, now) &&
     mod.syncToken({ DEVICE_TOKEN: 'tok-12345678901234567890' },
       base) === 'tok-12345678901234567890',
    name + ' missing tokenDeadAt expires');
  ok(!mod.tokenDeadActive(
      { ...base, tokenDeadAt: now + 86400000 }, now),
    name + ' future tokenDeadAt expires');
}
// 15 chunked download page: cursor walk covers all, byte cap.
const dlEvents = [];
for (let i = 1; i <= 5000; i++)
  dlEvents.push({ ...ev(i), modifiedAt: i });
let after = 0, seen = [], pages = 0, maxPageBytes = 0;
for (;;) {
  const pg = w.calendarDownloadPage(dlEvents, after, 500);
  pages++;
  maxPageBytes = Math.max(maxPageBytes,
    JSON.stringify(pg.events).length);
  seen.push(...pg.events.map(e => e.id));
  if (pg.nextAfterId == null) break;
  after = pg.nextAfterId;
  if (pages > 64) break;
}
ok(seen.length === 5000 && seen[0] === 1 && seen[4999] === 5000 &&
   new Set(seen).size === 5000, 'download pages cover 5000 once');
ok(maxPageBytes <= 1200000 + 5000,
  'download page byte cap (' + maxPageBytes + ')');
ok(w.calendarDownloadPage(dlEvents, 0, 500).total === 5000 &&
   w.calendarDownloadPage([], 0, 500).nextAfterId === null,
  'download total/empty page');
ok(w.calendarEventsVersion(dlEvents) !==
   w.calendarEventsVersion(dlEvents.slice(1)),
  'download version changes with set');
// 16 FCM text: max-size Bangla title/location/note <3500 total.
const big = w.calendarFcmText('ক'.repeat(300),
  '2027-01-15 09:00', 'খ'.repeat(2000), 'গ'.repeat(2000));
const payload = JSON.stringify({
  data: { type: 'calendar_reminder', alertId: 'cal-123456789-1893456000000',
    eventKey: '123456789:1893456000000', sev: '2', important: '1',
    title: big.title, body: big.body, ts: String(now), track: 'data' },
  notification: { title: big.title, body: big.body } });
ok(new TextEncoder().encode(payload).length < 3500,
  'calendar FCM payload <3500 bytes (' +
  new TextEncoder().encode(payload).length + ')');
ok(big.title === 'ক'.repeat(300), 'FCM title kept whole first');
ok(big.body.endsWith('…'), 'FCM note truncated with ellipsis');
const small = w.calendarFcmText('Meet', '2027-01-15 09:00',
  'Dhaka', 'bring papers');
ok(small.title === 'Meet' &&
   small.body === '2027-01-15 09:00  ·  Dhaka  ·  bring papers',
  'FCM small text unchanged');
ok(new TextEncoder().encode(w.truncateUtf8('ক'.repeat(100), 31))
    .length <= 31, 'truncateUtf8 byte-safe');
// 18 calParkAt never parks past next due/holiday, 2-min cap.
ok(w.calParkAt(now, now + 300000, now + 120000, now + 86400000)
   === now + 90000, 'calParkAt min with next due');
ok(w.calParkAt(now, now + 120000, Infinity, now + 60000)
   === now + 30000, 'calParkAt min with holiday + floor');
ok(w.calParkAt(now, now + 120000, Infinity, Infinity)
   === now + 120000, 'calParkAt desired when nothing due');
// 17/14/15/18 source-level guards.
ok(src.includes('degraded:route-fetch-failed') &&
   src.includes('degraded:route-partial') &&
   !src.includes('sources.route = "ok";\n    } else'),
  'route degraded not ok');
ok(src.includes('degraded:blocked-') &&
   src.includes('return none("polled/none")') &&
   src.includes('throttled:recent-poll'),
  'lightning blocked degraded, polled/none only real poll');
ok(src.includes('downloadLimit') &&
   src.includes('eventsNextAfterId') &&
   src.includes('calendarFcmText(d.e.title'),
  'server chunked download + FCM cap wired');
const gs = fs.readFileSync(
  'server-push/apps-script-watchdog/Code.gs', 'utf8');
ok(gs.includes('DEAD_TOKEN_TTL_MS = 7 * 24') &&
   gs.includes('deadTokenParkActive_(state.deadTokenAt') &&
   (gs.match(/state\.deadTokenAt = now/g) || []).length === 3,
  'apps script dead-token 7d expiry wired');
ok(bd.includes('downloadAfterId') &&
   bd.includes('eventsNextAfterId') &&
   bd.includes('kept>=2000') &&
   bd.includes('catchUps>=10'),
  'phone chunked download + shown cap 2000 + catch-up cap 10');
console.log(fails ? 'AUDIT_SERVER_DATA_FAILED ' + fails
  : 'AUDIT_SERVER_DATA_OK');
process.exit(fails ? 1 : 0);
