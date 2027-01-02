// Temperature accuracy gate regression (2027-01-02).
import * as w from '../server-push/worker/src/index.js';
let fails = 0;
const ok = (c, n) => { console.log((c ? 'PASS ' : 'FAIL ') + n); if (!c) fails++; };
const now = 1798833600000;
const base = { accepted: 22, acceptedAt: now - 5 * 60000, now };
// Acceptance: median 22->19, METAR flat => no alert, canonical 22.
let g = w.tempGatePure({ ...base, candidate: 19,
  metar: { temp: 21, obsMs: now - 10 * 60000, prevTemp: 21,
    prevObsMs: now - 40 * 60000 } });
ok(!g.alert && g.canonical === 22 && g.reason === 'metar-veto',
  'temp gate median jump vetoed by flat METAR');
// Genuine fall confirmed by METAR -2.
g = w.tempGatePure({ ...base, candidate: 19,
  metar: { temp: 19, obsMs: now - 10 * 60000, prevTemp: 21,
    prevObsMs: now - 40 * 60000 } });
ok(g.alert && g.canonical === 19 && g.verifiedBy === 'metar',
  'temp gate genuine fall alert');
// METAR -1 uncertain hold.
g = w.tempGatePure({ ...base, candidate: 19,
  metar: { temp: 20, obsMs: now - 10 * 60000, prevTemp: 21,
    prevObsMs: now - 40 * 60000 } });
ok(!g.alert && g.canonical === 22, 'temp gate -1 hold');
// Stale METAR + no backup => no alert.
g = w.tempGatePure({ ...base, candidate: 19,
  metar: { temp: 19, obsMs: now - 120 * 60000, prevTemp: 21,
    prevObsMs: now - 150 * 60000 } });
ok(!g.alert && g.canonical === 22, 'temp gate stale METAR no alert');
// WeatherAPI strict backup confirm.
g = w.tempGatePure({ ...base, candidate: 19, metar: null,
  weatherapi: { temp: 19.5, prevTemp: 22, prevAt: now - 60 * 60000,
    at: now - 5 * 60000 } });
ok(g.alert && g.verifiedBy === 'weatherapi_fallback',
  'temp gate weatherapi fallback');
// WeatherAPI mismatch => no alert.
g = w.tempGatePure({ ...base, candidate: 19, metar: null,
  weatherapi: { temp: 21, prevTemp: 22, prevAt: now - 60 * 60000,
    at: now - 5 * 60000 } });
ok(!g.alert && g.canonical === 22, 'temp gate mismatch no alert');
// Normal small change accepted, no alert.
g = w.tempGatePure({ ...base, candidate: 21.4, metar: null });
ok(!g.alert && g.canonical === 21.4, 'temp gate normal accept');
// Members changed => reset, no alert.
g = w.tempGatePure({ ...base, candidate: 19, members: 'a,b',
  prevMembers: 'a,b,c', metar: null });
ok(!g.alert && g.canonical === 19 && g.action === 'reset',
  'temp gate members reset');
// Gap >60m => reset.
g = w.tempGatePure({ candidate: 19, accepted: 22,
  acceptedAt: now - 70 * 60000, now, metar: null });
ok(!g.alert && g.action === 'reset', 'temp gate gap reset');
// Rising symmetric.
g = w.tempGatePure({ ...base, candidate: 25,
  metar: { temp: 24, obsMs: now - 10 * 60000, prevTemp: 22,
    prevObsMs: now - 40 * 60000 } });
ok(g.alert && g.canonical === 25, 'temp gate rising confirm');
ok(/^\d{1,2}:\d{2} [AP]M$/.test(w.dhakaClock(now)),
  'temp gate dhaka clock format');

// Blocker 1: stale WeatherAPI baseline (no/too-old prevAt)
// must never confirm, however big the delta.
g = w.tempGatePure({ ...base, candidate: 19, metar: null,
  weatherapi: { temp: 19.5, prevTemp: 22, at: now - 5 * 60000 } });
ok(!g.alert && g.canonical === 22,
  'temp gate wa no-timestamp baseline no confirm');
g = w.tempGatePure({ ...base, candidate: 19, metar: null,
  weatherapi: { temp: 19.5, prevTemp: 22,
    prevAt: now - 300 * 60000, at: now - 5 * 60000 } });
ok(!g.alert && g.canonical === 22,
  'temp gate wa stale baseline no confirm');
g = w.tempGatePure({ ...base, candidate: 19, metar: null,
  weatherapi: { temp: 19.5, prevTemp: 22,
    prevAt: now - 20 * 60000, at: now - 5 * 60000 } });
ok(!g.alert && g.canonical === 22,
  'temp gate wa too-young baseline no confirm');
// Baseline history: pick only 45-90m old, prune >2h.
let hist = w.waHistAdd([], 22, now - 60 * 60000, now);
hist = w.waHistAdd(hist, 21, now - 10 * 60000, now);
hist = w.waHistAdd(hist, 25, now - 180 * 60000, now);
const pick = w.waBaselinePick(hist, now);
ok(pick && pick.temp === 22 && hist.length === 2,
  'temp gate wa baseline pick 45-90m window');
// Blocker 2: gate WeatherAPI goes through tiered quota
// path, no direct fetch outside tiered/definition.
import { readFileSync } from 'node:fs';
const src = readFileSync(new URL(
  '../server-push/worker/src/index.js', import.meta.url), 'utf8');
const direct = [...src.matchAll(/fetchWeatherApi\(env/g)].length;
ok(src.includes('tiered("weatherapi", locKey') &&
  direct === 3 && !src.includes('await fetchWeatherApi'),
  'temp gate weatherapi tiered quota path only');
// Blocker 3: METAR pair is VGHS only, newer other station
// ignored.
const pair = w.metarPairPick([
  { icaoId: 'VGEG', lat: 23.9, lon: 90.4, temp: 15,
    obsTime: now / 1000 - 300 },
  { icaoId: 'VGHS', lat: 23.84, lon: 90.4, temp: 20,
    obsTime: now / 1000 - 600 },
  { icaoId: 'VGHS', lat: 23.84, lon: 90.4, temp: 22,
    obsTime: now / 1000 - 2400 },
], 23.54, 90.53);
ok(pair && pair.tempC === 20 && pair.prevTemp === 22,
  'temp gate metar VGHS only');
// Blocker 4: source identity every path; blend->main and
// main->blend both reset, main->main does not.
g = w.tempGatePure({ ...base, candidate: 19,
  members: 'main', prevMembers: 'a,b', metar: null });
ok(!g.alert && g.action === 'reset',
  'temp gate blend-to-main reset');
g = w.tempGatePure({ ...base, candidate: 19,
  members: 'a,b', prevMembers: 'main', metar: null });
ok(!g.alert && g.action === 'reset',
  'temp gate main-to-blend reset');
g = w.tempGatePure({ ...base, candidate: 21.4,
  members: 'main', prevMembers: 'main', metar: null });
ok(!g.alert && g.canonical === 21.4 && g.action === 'accept',
  'temp gate main-to-main normal');
// App parity guards (v5.22): VGHS-only METAR + identity reset.
const we = readFileSync(new URL(
  '../android/src/com/asif/abohawa/WeatherEngine.java',
  import.meta.url), 'utf8');
const pairFn = we.slice(we.indexOf('metarTempPair'),
  we.indexOf('metarSky'));
ok(pairFn.includes('\"VGHS\".equals(o.optString(\"icaoId\"'),
  'app metar VGHS only');
ok(we.includes('lastBlendMembers') && !we.includes('lastBlendN'),
  'app source identity not count');
ok(we.includes('blendMembers=mb.toString()')
  && we.includes('blendMembers=""; return null'),
  'app blend loss becomes main identity');
// Blocker (v5.23) 1: secondary write preserves primary
// gate state at a shared locKey; reset adopts main once.
const keepPrev = { blendMembers: 'a,b,c', waHist: [{ temp: 22, at: now - 3600000 }],
  waTemp: 22, waTempAt: now - 3600000, metarTemp: 21,
  metarObsMs: now - 600000 };
let keep = w.secondaryBaselineKeep(keepPrev, 'hold');
ok(keep.blendMembers === 'a,b,c' && keep.waHist.length === 1 &&
  keep.waTemp === 22 && keep.metarTemp === 21 &&
  keep.metarObsMs === now - 600000,
  'secondary keep preserves primary gate state on hold');
keep = w.secondaryBaselineKeep(keepPrev, 'reset');
ok(keep.blendMembers === 'main' && keep.waHist.length === 1 &&
  keep.metarTemp === 21,
  'secondary reset adopts main, keeps waHist/metar');
keep = w.secondaryBaselineKeep(null, 'accept');
ok(keep.blendMembers === 'main' && keep.waHist === undefined,
  'secondary keep no prev is main');
// Secondary gate identity: main candidate vs blend baseline
// resets (no false alert), then main vs main gates normally.
g = w.tempGatePure({ ...base, candidate: 19, members: 'main',
  prevMembers: 'a,b,c', metar: null });
ok(g.action === 'reset' && !g.alert,
  'secondary main vs blend baseline reset no alert');
// Blocker (v5.23) 2: hold neighbours. Candidate feels 41
// with prev 36 held => no heat crossing; swing suppressed.
ok(w.tempGateHeldFeels('hold', 41, 36) === 36 &&
  w.tempGateHeldFeels('accept', 41, 36) === 41 &&
  w.tempGateHeldFeels('reset', 41, 36) === 41 &&
  w.tempGateHeldFeels('hold', 41, NaN) === 41,
  'hold feels held at prev, accept uses candidate');
ok(!w.tempGateSwingOk('hold') && w.tempGateSwingOk('accept') &&
  w.tempGateSwingOk('reset'),
  'hold swing suppressed');
// Source guards: both server paths + app use held rules.
ok((src.match(/tempGateHeldFeels\(tempGate\.action/g) || []).length === 2 &&
  (src.match(/tempGateSwingOk\(tempGate\.action\)/g) || []).length === 2 &&
  src.includes('secondaryBaselineKeep(prevRaw, tempGate.action)'),
  'server primary+secondary held neighbours wired');
ok(we.includes('tempGateHold&&pr.contains("lastFeels")') &&
  we.includes('!tempGateHold&&Math.abs(tempIn3h-temp)>=6.0'),
  'app hold feels+swing wired');
// Blocker (v5.24): secondary caller identity. Blend
// baseline 22, secondary main candidate 19, METAR -2 must
// reset, never false-alert; and the caller must actually
// pass members/prevMembers (pure-only test is not enough).
g = w.tempGatePure({ ...base, candidate: 19, members: 'main',
  prevMembers: 'a,b,c',
  metar: { temp: 19, obsMs: now - 10 * 60000, prevTemp: 21,
    prevObsMs: now - 40 * 60000 } });
ok(g.action === 'reset' && !g.alert && g.canonical === 19,
  'secondary blend baseline main candidate metar -2 no false alert');
const light = src.slice(src.indexOf('async function lightPlaceCheck'),
  src.indexOf('async function noteMainSource'));
ok(light.includes('members: "main", prevMembers') &&
  light.includes('const prevMembers = prevRaw ? prevRaw.blendMembers || "" : "";') &&
  light.includes('prevMembers === "main")'),
  'secondary caller passes source identity to gate');

// v5.25 review fixes.
// 1: runCheck caller has no duplicate members keys.
const runCheck = src.slice(src.indexOf('async function runCheck'),
  src.indexOf('async function lightPlaceCheck'));
ok((runCheck.match(/members, prevMembers,/g) || []).length === 1 &&
  !runCheck.includes('members: "main",\n      prevMembers'),
  'runCheck gate caller single members key');
// 5: METAR usable only with prev pair; lone/future/stale
// report must leave WeatherAPI fallback open.
ok(w.metarGateUsable({ tempC: 19, obsMs: now - 10 * 60000,
    prevTemp: 21, prevObsMs: now - 40 * 60000 }, null, now) &&
  !w.metarGateUsable({ tempC: 19, obsMs: now - 10 * 60000 }, null, now) &&
  !w.metarGateUsable({ tempC: 19, obsMs: now + 30 * 60000,
    prevTemp: 21, prevObsMs: now }, null, now) &&
  !w.metarGateUsable({ tempC: 19, obsMs: now - 10 * 60000,
    prevTemp: 21, prevObsMs: now - 130 * 60000 }, null, now) &&
  w.metarGateUsable({ tempC: 19, obsMs: now - 10 * 60000 },
    { metarTemp: 21, metarObsMs: now - 40 * 60000 }, now) &&
  // Conflicted prev time must not pair with stored temp:
  // stored pair is 180 min old, gap too wide, not usable.
  !w.metarGateUsable({ tempC: 24, obsMs: now - 10 * 60000,
      prevObsMs: now - 70 * 60000 },
    { metarTemp: 20, metarObsMs: now - 180 * 60000 }, now),
  'metar usable needs fresh pair, else WA fallback');
// 5b: WeatherAPI without obs time / future-dated never confirms.
g = w.tempGatePure({ ...base, candidate: 19, metar: null,
  weatherapi: { temp: 19.5, prevTemp: 22, prevAt: now - 60 * 60000, at: 0 } });
ok(!g.alert, 'weatherapi no obs time no confirm');
g = w.tempGatePure({ ...base, candidate: 19, metar: null,
  weatherapi: { temp: 19.5, prevTemp: 22, prevAt: now - 60 * 60000,
    at: now + 60 * 60000 } });
ok(!g.alert, 'weatherapi future obs no confirm');
ok(src.includes('const at = wa.obsMs || 0;'),
  'weatherapi fetch time not substituted');
// 2: Java blend spread on inliers, members filtered.
ok(we.includes('inT.get(inT.size()-1)-inT.get(0)>7') &&
  we.includes('Math.abs(vals[i][0]-med0)<=4') &&
  we.includes('if(inT.size()<2){ blendMembers=""; return null; }'),
  'app blend outlier spread+members filtered');
// 3: Java METAR latest obsTime wins.
ok(we.includes('obs>bestObs') && we.includes('bestObs<=0'),
  'app metar latest obsTime pick');
// 4: no early apply; identity saved with final baseline,
// lastTempAt fallback is lastCheck.
ok(!we.includes('putBoolean("tempGateHold",g[2]==1).apply()') &&
  we.includes('putString("lastBlendMembers",tempGateMembers)') &&
  we.includes('pr.getLong("lastTempAt",pr.getLong("lastCheck",now))'),
  'app baseline identity saved atomically, lastTempAt fallback');

console.log(fails ? 'TEMP_GATE_FAIL' : 'TEMP_GATE_OK');
process.exit(fails ? 1 : 0);
