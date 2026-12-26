// v4.97 deferred pair: timezone storage migration +
// holiday deletion protocol (pure server helpers).
import * as w from '../server-push/worker/src/index.js';
let fails = 0;
const ok = (c, n) => { console.log((c ? 'PASS ' : 'FAIL ') + n); if (!c) fails++; };

// Legacy event: date = Dhaka midnight 2027-01-15 (= Jan 14 18:00Z).
const legacy = w.cleanCalendarEvents([{ id: 1,
  date: Date.UTC(2027, 0, 14, 18), title: 'Class', startMin: 540,
  endMin: 600, reminderMin: 10, repeat: 0, modifiedAt: 1000 }])[0];
ok(legacy.dateKey === '2027-01-15' && legacy.tz === 'Asia/Dhaka',
  'legacy Dhaka date migrates to civil dateKey v4.97');
ok(legacy.date === Date.UTC(2027, 0, 14, 18),
  'legacy date normalised to event-tz midnight v4.97');
// 09:00 Dhaka = 03:00Z, same instant from any phone zone.
ok(w.calOccurrence(legacy, 0) === Date.UTC(2027, 0, 15, 3),
  'occurrence instant anchored in event tz v4.97');
// Berlin event across DST: daily 09:00, Mar 27 CET(+1)=08:00Z,
// Mar 29 CEST(+2)=07:00Z (DST starts Mar 28 2027).
const berlin = w.cleanCalendarEvents([{ id: 2, date: 1,
  dateKey: '2027-03-27', tz: 'Europe/Berlin', title: 'Kurs',
  startMin: 540, endMin: 600, reminderMin: 10, repeat: 1,
  modifiedAt: 1000 }])[0];
ok(berlin.dateKey === '2027-03-27' && berlin.tz === 'Europe/Berlin',
  'dateKey/tz preserved v4.97');
const o1 = w.calOccurrence(berlin, Date.UTC(2027, 2, 27));
const o2 = w.calOccurrence(berlin, o1 + 1);
const o3 = w.calOccurrence(berlin, o2 + 1);
ok(o1 === Date.UTC(2027, 2, 27, 8) && o3 === Date.UTC(2027, 2, 29, 7),
  'daily repeat keeps wall time across DST v4.97');
// Invalid dateKey/tz repaired from legacy Dhaka date.
const bad = w.cleanCalendarEvents([{ id: 3,
  date: Date.UTC(2027, 0, 14, 18), dateKey: '2027-02-30',
  tz: 'Mars/Olympus', title: 'X', startMin: 540, endMin: 600,
  reminderMin: -1, repeat: 0, modifiedAt: 1 }])[0];
ok(bad.dateKey === '2027-01-15' && bad.tz === 'Asia/Dhaka',
  'invalid dateKey/tz repaired v4.97');
ok(w.validDateKey('2028-02-29') && !w.validDateKey('2027-02-29'),
  'dateKey leap validation v4.97');
// Holiday deletion: tombstone removes built-in, override/add keep.
const hol = w.mergedHolidays({ '2027-03-10': null,
  '2027-03-11': 'Eid-ul-Fitr *', '2027-03-12': '__deleted__',
  '2027-12-25': '', 'bad-key': null, '2027-06-16': 42 });
ok(!('2027-03-10' in hol.holidays) && !('2027-03-12' in hol.holidays)
  && !('2027-12-25' in hol.holidays),
  'deleted built-in holidays removed v4.97');
ok(hol.holidays['2027-03-11'] === 'Eid-ul-Fitr *'
  && hol.holidays['2027-06-16'] === 'Ashura *',
  'override kept, non-string extra ignored v4.97');
ok(JSON.stringify(hol.deleted) ===
  JSON.stringify(['2027-03-10', '2027-03-12', '2027-12-25']),
  'holidayDeleted tombstones listed v4.97');
console.log(fails ? 'PHASE7_PURE_FAILED ' + fails : 'PHASE7_PURE_OK');
process.exit(fails ? 1 : 0);
