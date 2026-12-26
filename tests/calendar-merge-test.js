// v4.92 server calendar merge tests: extract the pure merge
// functions from the worker and exercise them directly.
const fs = require("fs");
const src = fs.readFileSync("server-push/worker/src/index.js", "utf8");
const start = src.indexOf("function validDateKey(k)"); // v4.97 tz helpers
const end = src.indexOf("async function calendarSync(req, env)");
if (start < 0 || end < 0) { console.error("FAIL extract"); process.exit(1); }
const num = v => { const n = Number(v); return Number.isFinite(n) ? n : null; };
eval(src.slice(start, end));
let fails = 0;
const ok = (c, name) => { if (!c) { console.error("FAIL " + name); fails++; } };
const ev = (id, modifiedAt, title) => cleanCalendarEvents([{
  id, date: Date.UTC(2026, 11, 27), title: title || ("E" + id),
  startMin: 540, endMin: 600, allDay: true, important: true,
  importantDay: false, location: "Munshiganj", birthYear: 2003,
  modifiedAt, reminderMin: 10, repeat: 0, note: "n" }])[0];
// full fields preserved
const full = ev(1, 1000);
ok(full.endMin === 600 && full.allDay && full.important &&
   full.location === "Munshiganj" && full.birthYear === 2003,
   "full fields preserved");
// tombstone beats stale copy (no resurrection)
let m = mergeCalendarSets([ev(1, 1000)], [], 1000,
  [], [{ id: 1, deletedAt: 2000 }], 2000);
ok(m.events.length === 0 && m.tombstones.length === 1, "tombstone wins");
// edit after delete wins + clears tombstone
m = mergeCalendarSets([], [{ id: 1, deletedAt: 2000 }], 2000,
  [ev(1, 3000)], [], 3000);
ok(m.events.length === 1 && m.tombstones.length === 0, "edit after delete");
// concurrent adds both survive
m = mergeCalendarSets([ev(1, 1000)], [], 1000, [ev(2, 1000)], [], 1000);
ok(m.events.length === 2, "concurrent adds");
// newer edit wins
m = mergeCalendarSets([ev(1, 1000, "old")], [], 1000,
  [ev(1, 2000, "new")], [], 2000);
ok(m.events[0].title === "new", "newer edit wins");
// legacy event (modifiedAt 0) deleted by tombstone
const legacy = ev(1, 0);
m = mergeCalendarSets([legacy], [], 5000,
  [], [{ id: 1, deletedAt: 2000 }], 2000);
ok(m.events.length === 0, "legacy tombstone");
console.log(fails === 0 ? "CALENDAR_MERGE_OK" : "CALENDAR_MERGE_FAILED");
process.exit(fails ? 1 : 0);
