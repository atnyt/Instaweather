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
console.log(fails ? 'AUDIT_SERVER_DATA_FAILED ' + fails
  : 'AUDIT_SERVER_DATA_OK');
process.exit(fails ? 1 : 0);
