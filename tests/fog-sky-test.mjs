// Fog+Cloudy weighted evidence shared vectors (2027-01-02).
// The SAME vectors run in JS fogSkyPure and in Java
// WeatherEngine.fogSkyPure (driver compiled below, in
// package com.asif.abohawa, like tests/selfcheck.sh
// compiles the app). Java row contract (10 cols):
// {kind,distKm,obsMs,visM,phenom,cloudPct,
//  visObsMs,phenomObsMs,cloudObsMs,cloudDistKm}
// cols 6-8 are the per-field report times, col 9 the
// cloud field's own station distance (borrowed cloud);
// a 6-col row ages every field by obsMs and weights
// cloud by distKm. local contract:
// {spreadC,rh,modelVisM,modelCloudPct,modelFogCode}.
// Returns {state,score,skyCode,visM,visSource}.
import * as w from '../server-push/worker/src/index.js';
import { execFileSync } from 'child_process';
import { existsSync, mkdtempSync, writeFileSync,
  readdirSync } from 'fs';
import { tmpdir } from 'os';
import { join, dirname } from 'path';
import { fileURLToPath } from 'url';

let fails = 0;
const ok = (c, n) => {
  console.log((c ? 'PASS ' : 'FAIL ') + n);
  if (!c) fails++;
};
const now = 1798873800000, M = 60000;
const dry = [6, 60, 20000, 10, 0];
const sat = [0.5, 98, 800, 90, 1];
// ev row: [kind,distKm,ageMin,visM,phenom,cloudPct,
//          visAgeMin?,phenomAgeMin?,cloudAgeMin?,
//          cloudDistKm?]
// vector: [name, evRows, local, prevSky, expect]
// expect: {state?,sky?,visM?,visSource?,scoreLt?}
const V = [
  ['distant fog dry no pill',
    [[0, 36, 10, 700, 2, 100]], dry, 0, { state: 1 }],
  ['distant fog saturated likely',
    [[0, 36, 10, 700, 2, 100]], sat, 0, { state: 2 }],
  ['near station fog confirmed',
    [[0, 8, 10, 500, 2, 100]], dry, 0,
    { state: 3, visM: 500, visSource: 2 }],
  ['distant clear does not cancel local fog',
    [[0, 8, 10, 500, 2, -1], [1, 40, 10, 8000, 0, -1]],
    sat, 0, { state: 3 }],
  ['near clear 2000 clear state',
    [[0, 8, 10, 2000, 0, -1]], dry, 0, { state: -1 }],
  ['mist band unknown not clear',
    [[0, 8, 10, 1200, 0, -1]], dry, 0, { state: 0 }],
  ['VCFG partial distant no pill',
    [[0, 36, 10, 700, 1, -1]], dry, 0, { state: 0 }],
  ['haze low vis not fog',
    [[0, 8, 10, 700, -1, -1]], sat, 0, { state: -1 }],
  ['stale METAR unknown',
    [[0, 8, 80, 500, 2, -1]], sat, 0, { state: 0 }],
  ['BMD fog desc near saturated confirmed',
    [[1, 12, 30, -1, 2, -1]], sat, 0, { state: 3 }],
  ['API family cap dry no pill',
    [[2, -1, 5, 500, 2, -1], [3, -1, 5, 500, 2, -1],
     [4, -1, 5, 500, 1, -1]], dry, 0, { state: 1 }],
  ['distant OVC does not force cloudy',
    [[0, 60, 10, 9000, 0, 100]],
    [6, 60, 20000, 5, 0], 3, { sky: 0 }],
  ['cloudy hysteresis hold 70',
    [], [6, 60, 20000, 70, 0], 3, { sky: 3 }],
  ['cloudy lowers at 50',
    [], [6, 60, 20000, 50, 0], 3, { sky: 2 }],
  ['cloudy down to partly at 20',
    [], [6, 60, 20000, 20, 0], 3, { sky: 1 }],
  ['cloudy down to clear at 5',
    [], [6, 60, 20000, 5, 0], 3, { sky: 0 }],
  ['canonical vis station over model',
    [[0, 20, 10, 700, 2, -1]], sat, 0,
    { visM: 700, visSource: 2 }],
  // BMD per-field timestamps: old fog desc (170m) beside
  // fresh mist vis must not vote at fresh weight.
  ['BMD old fog desc fresh mist not fresh fog',
    [[1, 12, 10, 800, 2, -1, 10, 170, 10]], dry, 0,
    { state: 1 }],
  // Fresh fog desc must not be cancelled by old clear vis.
  ['BMD fresh fog desc old clear vis confirmed',
    [[1, 12, 10, 2000, 2, -1, 170, 10, 10]], sat, 0,
    { state: 3 }],
  // Fresh clear vis kills old fog desc.
  ['BMD fresh clear vis old fog desc clear',
    [[1, 12, 10, 2000, 2, -1, 10, 170, 10]], sat, 0,
    { state: -1 }],
  // Cloud ages by its own report: fresh cloud counts,
  // dead cloud does not, beside old vis/fog fields.
  ['BMD fresh cloud counts old fields',
    [[1, 12, 170, 800, 2, 100, 170, 170, 10]],
    [6, 60, 20000, 0, 0], 0, { sky: 2 }],
  ['BMD dead cloud ignored',
    [[1, 12, 170, 800, 2, 100, 170, 170, 200]],
    [6, 60, 20000, 0, 0], 0, { sky: 0 }],
  ['BMD fog desc half-age likely',
    [[1, 12, 100, -1, 2, -1]], sat, 0, { state: 2 }],
  // Canonical vis: freshest first, then nearest.
  ['canonical vis freshest beats nearer stale',
    [[1, 8, 100, 300, 2, -1], [0, 30, 10, 6000, 0, -1]],
    dry, 0, { visM: 6000, visSource: 2 }],
  ['canonical vis nearest among fresh',
    [[0, 30, 10, 6000, 0, -1], [0, 8, 10, 500, 2, -1]],
    dry, 0, { visM: 500, visSource: 2 }],
  ['canonical vis freshest API',
    [[2, -1, 60, 300, 2, -1], [3, -1, 5, 9000, 0, -1]],
    dry, 0, { visM: 9000, visSource: 1 }],
  // API contradiction never erases station fog.
  ['API clear does not erase station fog',
    [[0, 8, 10, 500, 2, -1], [2, -1, 5, 10000, 0, -1],
     [3, -1, 5, 10000, 0, -1], [4, -1, 5, 10000, 0, -1]],
    dry, 0, { state: 3 }],
  // API-only fog at most likely, never confirmed.
  ['API only fog capped likely',
    [[2, -1, 5, 500, 2, -1], [3, -1, 5, 500, 2, -1],
     [4, -1, 5, 500, 1, -1]], sat, 0, { state: 2 }],
  ['API only clear not clear state',
    [[2, -1, 5, 10000, 0, -1], [3, -1, 5, 10000, 0, -1]],
    dry, 0, { state: 0 }],
  ['station clear beats API fog',
    [[0, 8, 10, 8000, 0, -1], [2, -1, 5, 500, 2, -1],
     [3, -1, 5, 500, 2, -1]], sat, 0, { state: 0 }],
  // Broken readings earn no vote.
  ['station dist negative no vote',
    [[0, -5, 10, 500, 2, -1]], sat, 0,
    { state: 0, visM: 800, visSource: 0 }],
  ['station dist NaN no vote',
    [[0, NaN, 10, 500, 2, -1]], sat, 0, { state: 0 }],
  ['vis NaN no fog credit',
    [[0, 8, 10, NaN, 2, -1]], sat, 0,
    { state: 0, visM: 800, visSource: 0 }],
  ['cloud NaN model sky stands',
    [[0, 8, 10, 8000, 0, NaN]],
    [6, 60, 20000, 90, 0], 0, { sky: 3 }],
  ['phenom NaN clear vis still clear',
    [[0, 8, 10, 2000, NaN, -1]], dry, 0, { state: -1 }],
  ['future obs no vote',
    [[0, 8, -30, 500, 2, -1]], sat, 0, { state: 0 }],
  // RH unknown is not dry: soft veto must not fire.
  ['distant fog rh unknown no veto',
    [[0, 20, 10, 700, 2, 100]], [6, NaN, 20000, 10, 0], 0,
    { state: 2 }],
  ['distant fog rh sentinel no veto',
    [[0, 20, 10, 700, 2, 100]], [6, -1, 20000, 10, 0], 0,
    { state: 2 }],
  ['google partial fog corroboration likely',
    [[4, -1, 5, 800, 1, -1]], sat, 0, { state: 2 }],
  // Borrowed cloud: weighted by its OWN station
  // distance (col 9), aged by its OWN report time.
  // Far pick (36 km) + near fresh cloud (8 km) counts
  // at near weight: sky rises. Aged by the pick it
  // would stay partly.
  ['borrowed near cloud weights near not far pick',
    [[0, 36, 10, 9000, 0, 100, 10, 10, 10, 8]],
    [6, 60, 20000, 0, 0], 0, { sky: 2 }],
  // Near pick + far borrowed cloud must not inflate:
  // cloud weight is the far station's, sky stays low.
  ['borrowed far cloud not inflated by near pick',
    [[0, 8, 10, 9000, 0, 100, 10, 10, 10, 40]],
    [6, 60, 20000, 0, 0], 0, { sky: 1 }],
  // Borrowed cloud report dead (>75 min) beside a
  // fresh pick: no cloud vote at all.
  ['borrowed dead cloud ignored fresh pick',
    [[0, 36, 10, 9000, 0, 100, 10, 10, 80, 8]],
    [6, 60, 20000, 0, 0], 0, { sky: 0 }],
  // Contradiction by RAW report time, not bucketed
  // age factor: BMD 80-min clear vis + 5-min fog desc
  // share factor 1.0; old clear must not kill new fog
  // (was score -4 state -1 false all-clear).
  ['BMD fresh fog desc beats old clear vis same bucket',
    [[1, 8, 5, 5000, 2, -1, 80, 5, 5]], sat, 0,
    { state: 3, visM: 800, visSource: 0 }],
  ['BMD fresh clear vis beats old fog desc same bucket',
    [[1, 8, 5, 5000, 2, -1, 5, 80, 5]], sat, 0,
    { state: -1 }],
  ['BMD equal-time clear vis wins contradiction',
    [[1, 8, 30, 5000, 2, -1, 30, 30, 30]], sat, 0,
    { state: -1 }],
  ['METAR fresh fog desc beats old clear vis same bucket',
    [[0, 8, 5, 5000, 2, -1, 40, 5, 5]], sat, 0,
    { state: 3, visM: 800, visSource: 0 }],
  ['future clear vis never kills fresh fog desc',
    [[1, 8, 5, 5000, 2, -1, -30, 5, 5]], sat, 0,
    { state: 3, visM: 800, visSource: 0 }],
  // Superseded clear vis is not canonical: another
  // station / API row supplies the display value.
  ['superseded clear vis other station canonical',
    [[1, 8, 5, 5000, 2, -1, 80, 5, 5],
     [0, 20, 10, 600, 2, -1]], sat, 0,
    { state: 3, visM: 600, visSource: 2 }],
  ['superseded API clear vis model canonical',
    [[2, -1, 5, 5000, 2, -1, 40, 5, 5]], sat, 0,
    { visM: 800, visSource: 0 }],
  // Equal age/dist/obs canonical tie: lowest vis wins
  // in either evidence order (deterministic).
  ['canonical equal tie lowest vis first',
    [[0, 8, 10, 2000, 0, -1], [0, 8, 10, 5000, 0, -1]],
    dry, 0, { visM: 2000, visSource: 2 }],
  ['canonical equal tie lowest vis last',
    [[0, 8, 10, 5000, 0, -1], [0, 8, 10, 2000, 0, -1]],
    dry, 0, { visM: 2000, visSource: 2 }],
  ['canonical API equal tie lowest vis',
    [[2, -1, 5, 9000, 0, -1], [3, -1, 5, 3000, 0, -1]],
    dry, 0, { visM: 3000, visSource: 1 }],
  // BMD borrowed cloud same rule (kind 1, 180 min age).
  ['BMD borrowed near cloud weights near',
    [[1, 40, 10, 9000, 0, 100, 10, 10, 10, 8]],
    [6, 60, 20000, 0, 0], 0, { sky: 2 }],
];

const jsRows = rows => rows.map(r => ({
  kind: r[0], distKm: r[1], obsMs: now - r[2] * M,
  visM: r[3], phenom: r[4], cloudPct: r[5],
  visObsMs: now - (r[6] != null ? r[6] : r[2]) * M,
  phenomObsMs: now - (r[7] != null ? r[7] : r[2]) * M,
  cloudObsMs: now - (r[8] != null ? r[8] : r[2]) * M,
  cloudDistKm: r[9] != null ? r[9] : r[1],
}));
const jsLocal = l => ({ spread: l[0], rh: l[1],
  modelVisM: l[2], modelCloudPct: l[3], modelFog: l[4] });

const jsResults = [];
for (const [name, rows, local, prevSky, exp] of V) {
  const r = w.fogSkyPure(jsRows(rows), jsLocal(local),
    now, prevSky);
  jsResults.push(r);
  let good = true;
  if (exp.state != null && r.state !== exp.state) good = false;
  if (exp.sky != null && r.sky !== exp.sky) good = false;
  if (exp.visM != null && r.visM !== exp.visM) good = false;
  if (exp.visSource != null &&
      r.visSource !== exp.visSource) good = false;
  ok(good, 'JS ' + name + ' -> state ' + r.state +
    ' sky ' + r.sky + ' vis ' + r.visM + '/' + r.visSource);
}

// ---- JS-only pure helpers ----
const H = 3600000;
// METAR nearest-shadow: dead nearest, live farther wins;
// future-dated and >90km never win.
let pick = w.metarPickPure([
  { distKm: 8, obsMs: now - 80 * M, visM: 500, phenom: 2,
    cloudPct: 100, id: 'dead' },
  { distKm: 36, obsMs: now - 10 * M, visM: 6000, phenom: 0,
    cloudPct: 0, id: 'live' }], now);
ok(pick && pick.id === 'live',
  'METAR dead nearest does not shadow live farther');
pick = w.metarPickPure([
  { distKm: 8, obsMs: now + 30 * M, visM: 500, phenom: 2,
    cloudPct: 100, id: 'future' },
  { distKm: 36, obsMs: now - 10 * M, visM: 6000, phenom: 0,
    cloudPct: 0, id: 'live' }], now);
ok(pick && pick.id === 'live',
  'METAR future nearest does not shadow live');
ok(w.metarPickPure([{ distKm: 95, obsMs: now, visM: 500,
    phenom: 2, cloudPct: 100 }], now) === null,
  'METAR beyond 90km no pick');
// Evidence tier before distance (app parity): cloud-only
// or zero-field nearest never shadows farther fog/vis.
pick = w.metarPickPure([
  { distKm: 8, obsMs: now - 10 * M, visM: -1, phenom: 0,
    cloudPct: 100, id: 'cloudonly' },
  { distKm: 36, obsMs: now - 10 * M, visM: 500, phenom: 2,
    cloudPct: 100, id: 'fog' }], now);
ok(pick && pick.id === 'fog',
  'METAR cloud-only nearest does not shadow fog farther');
pick = w.metarPickPure([
  { distKm: 8, obsMs: now - 10 * M, visM: -1, phenom: 0,
    cloudPct: -1, id: 'empty' },
  { distKm: 36, obsMs: now - 10 * M, visM: 6000, phenom: 0,
    cloudPct: 0, id: 'vis' }], now);
ok(pick && pick.id === 'vis',
  'METAR zero-field nearest does not shadow vis farther');
pick = w.metarPickPure([
  { distKm: 8, obsMs: now - 10 * M, visM: -1, phenom: 1,
    cloudPct: -1, id: 'partial' },
  { distKm: 36, obsMs: now - 10 * M, visM: -1, phenom: 0,
    cloudPct: 75, id: 'cloud' }], now);
ok(pick && pick.id === 'cloud',
  'METAR phenom1-only skipped, cloud tier wins (app parity)');
pick = w.metarPickPure([
  { distKm: 8, obsMs: now - 10 * M, visM: -1, phenom: 0,
    cloudPct: 100, id: 'nearcloud' },
  { distKm: 60, obsMs: now - 10 * M, visM: 500, phenom: 2,
    cloudPct: 100, id: 'farfog' }], now);
ok(pick && pick.id === 'nearcloud',
  'METAR zero-weight far fog does not shadow near cloud');
pick = w.metarPickPure([
  { distKm: 20, obsMs: now - 10 * M, visM: 500, phenom: 2,
    cloudPct: -1, id: 'fog' },
  { distKm: 8, obsMs: now - 10 * M, visM: -1, phenom: 0,
    cloudPct: 75, id: 'cloud' }], now);
ok(pick && pick.id === 'fog' && pick.cloudPct === 75,
  'METAR fog pick fills cloud from near cloud station');
// BMD nearest-shadow: dead nearest, live farther wins;
// fog-desc-only station counts.
pick = w.bmdPickPure([
  { d: 8, visM: 500, visRep: now - 200 * M, pwRep: 0,
    cloud: -1, cloudRep: 0, id: 'dead' },
  { d: 30, visM: 6000, visRep: now - 10 * M, pwRep: 0,
    cloud: -1, cloudRep: 0, id: 'live' }], now);
ok(pick && pick.id === 'live',
  'BMD dead nearest does not shadow live farther');
pick = w.bmdPickPure([
  { d: 12, visM: -1, visRep: 0, fogDesc: 2,
    pwRep: now - 10 * M,
    cloud: -1, cloudRep: 0, id: 'desc' }], now);
ok(pick && pick.id === 'desc',
  'BMD fog-desc-only station counts');
// Evidence tier before distance (app parity): fresh
// non-fog present-weather or cloud-only nearest never
// shadows a farther real-fog/visibility station.
pick = w.bmdPickPure([
  { d: 8, visM: -1, visRep: 0, fogDesc: 0,
    pwRep: now - 10 * M, cloud: -1, cloudRep: 0,
    id: 'nonfogpw' },
  { d: 30, visM: 500, visRep: now - 10 * M, fogDesc: 2,
    pwRep: now - 10 * M, cloud: 100, cloudRep: now - 10 * M,
    id: 'fog' }], now);
ok(pick && pick.id === 'fog',
  'BMD non-fog pw nearest does not shadow fog farther');
pick = w.bmdPickPure([
  { d: 8, visM: -1, visRep: 0, fogDesc: 0, pwRep: 0,
    cloud: 100, cloudRep: now - 10 * M, id: 'cloudonly' },
  { d: 30, visM: 6000, visRep: now - 10 * M, fogDesc: 0,
    pwRep: 0, cloud: 0, cloudRep: now - 10 * M, id: 'vis' }],
  now);
ok(pick && pick.id === 'vis',
  'BMD cloud-only nearest does not shadow vis farther');
ok(w.bmdPickPure([
  { d: 8, visM: -1, visRep: 0, fogDesc: 0,
    pwRep: now - 10 * M, cloud: -1, cloudRep: 0 }], now)
  === null,
  'BMD non-fog pw alone is zero-vote, no pick');
// CAVOK / cloud covers / exact tokens.
ok(w.metarCloudPct('CAVOK') === 0 &&
   w.metarCloudPct('OVC') === 100 &&
   w.metarCloudPct('VV') === 100 &&
   w.metarCloudPct('FEW') === 25 &&
   w.metarCloudPct('') === -1 &&
   w.metarCloudPct(null) === -1,
  'METAR cloud pct CAVOK/OVC/FEW/absent');
ok(w.metarPhenom(['CAVOK']) === 0 &&
   w.metarPhenom(['FG']) === 2 &&
   w.metarPhenom(['-FG']) === 2 &&
   w.metarPhenom(['VCFG']) === 1 &&
   w.metarPhenom(['BR']) === 0 &&
   w.metarPhenom(['HZ']) === -1,
  'METAR phenom exact tokens CAVOK/FG/VCFG/BR/HZ');
ok(w.googlePhenomPure('FOG') === 1 &&
   w.googlePhenomPure('fog') === 1 &&
   w.googlePhenomPure('LIGHT_FOG') === 0 &&
   w.googlePhenomPure('HAZE') === 0 &&
   w.googlePhenomPure('') === 0,
  'Google exact FOG only');
// BMD description phenom: plain/freezing/dense fog
// exact, shallow/patchy/vicinity partial, mist/haze 0.
ok(w.bmdFogPhenomPure('FOG OR ICE FOG, SKY VISIBLE') === 2 &&
   w.bmdFogPhenomPure('FOG OR ICE FOG, SKY INVISIBLE') === 2 &&
   w.bmdFogPhenomPure('FOG OR ICE FOG AT A DISTANCE AT THE TIME OF OBSERVATION, BUT NOT AT THE STATION DURING THE PRECEDING HOUR, THE FOG OR ICE FOG EXTENDING TO A LEVEL ABOVE THAT OF THE OBSERVER') === 1 &&
   w.bmdFogPhenomPure('FOG OR ICE FOG IN PATCHES') === 1 &&
   w.bmdFogPhenomPure('FOG OR ICE FOG') === 0 &&
   w.bmdFogPhenomPure('PATCHES') === 1 &&
   w.bmdFogPhenomPure('MORE OR LESS CONTINUOUS') === 1 &&
   w.bmdFogPhenomPure('MIST') === 0 &&
   w.bmdFogPhenomPure('HAZE') === 0 &&
   w.bmdFogPhenomPure('') === 0 &&
   w.bmdFogPhenomPure(null) === 0,
  'BMD fog description phenom exact/partial/ceased/none');
// Borrowed cloud carries own obs/dist through picks.
pick = w.metarPickPure([
  { distKm: 36, obsMs: now - 10 * M, visM: 500, phenom: 2,
    cloudPct: -1, id: 'fog' },
  { distKm: 8, obsMs: now - 70 * M, visM: -1, phenom: 0,
    cloudPct: 75, id: 'cloud' }], now);
ok(pick && pick.id === 'fog' && pick.cloudPct === 75 &&
   pick.cloudObsMs === now - 70 * M &&
   pick.cloudDistKm === 8,
  'METAR borrowed cloud keeps own obs/dist');
pick = w.bmdPickPure([
  { d: 30, visM: 500, visRep: now - 10 * M, fogDesc: 2,
    pwRep: now - 10 * M, cloud: -1, cloudRep: 0,
    id: 'fog' },
  { d: 8, visM: -1, visRep: 0, fogDesc: 0, pwRep: 0,
    cloud: 100, cloudRep: now - 100 * M, id: 'cloud' }],
  now);
ok(pick && pick.id === 'fog' && pick.cloud === 100 &&
   pick.cloudRep === now - 100 * M &&
   pick.cloudDistKm === 8,
  'BMD borrowed cloud keeps own rep/dist');
// Partial BMD fog desc alone is not tier1 evidence.
ok(w.bmdPickPure([
  { d: 12, visM: -1, visRep: 0, fogDesc: 1,
    pwRep: now - 10 * M, cloud: -1, cloudRep: 0 }], now)
  === null,
  'BMD partial fog desc alone zero-vote, no pick');
// Fog alert 3 -> 2 -> 3 re-trigger guard.
ok(w.fogAlertDuePure(true, false, null, null, 0, now) === true,
  'fog alert first confirmation due');
ok(w.fogAlertDuePure(true, true, 3, 45, now - H, now) === false,
  'fog alert still confirmed no re-alert');
ok(w.fogAlertDuePure(true, true, 2, 45, now - H, now) === false,
  'fog alert 3-2-3 dip no re-alert');
ok(w.fogAlertDuePure(true, true, 2, 45, 0, now) === true,
  'fog alert likely then first confirm due');
ok(w.fogAlertDuePure(true, true, 1, 3, now - H, now) === false,
  'fog alert possible dip no duplicate');
ok(w.fogAlertDuePure(true, true, 0, 3, now - H, now) === false,
  'fog alert unknown dip no duplicate');
ok(w.fogAlertDuePure(true, true, 0, 3, now - 7 * H, now) === true,
  'fog alert unknown dip after 6h due again');
ok(w.fogAlertDuePure(true, true, -1, 0, now - H, now) === true,
  'fog alert after clear due (new episode)');
ok(w.fogAlertDuePure(true, true, 2, 45, now - 7 * H, now) === true,
  'fog alert after 6h episode due again');
ok(w.fogAlertDuePure(false, true, 2, 45, 0, now) === false,
  'fog alert not confirmed never due');

// Fraction visibility (Java metarVisibM parity): "1/2"
// is 805 m fog, never 1 mile clear.
ok(Math.abs(w.metarVisibM('1/2') - 804.67) < 1 &&
   Math.abs(w.metarVisibM('1 1/2') - 2414.01) < 1 &&
   Math.abs(w.metarVisibM('10+') - 16093.4) < 1 &&
   Math.abs(w.metarVisibM(0.25) - 402.335) < 1 &&
   w.metarVisibM('1/0') === -1 && w.metarVisibM(null) === -1 &&
   w.metarVisibM('') === -1 && w.metarVisibM(-1) === -1,
  'METAR fraction visibility parse');
// NOAA raw: TEMPO/BECMG/RMK never leak into current obs.
ok(JSON.stringify(w.noaaMetarTokensPure(
     ['0800','FG','TEMPO','9999','NSC'])) ===
     JSON.stringify(['0800','FG']) &&
   JSON.stringify(w.noaaMetarTokensPure(
     ['9999','RMK','FG','BANK'])) ===
     JSON.stringify(['9999']) &&
   JSON.stringify(w.noaaMetarTokensPure(
     ['5000','BR','BECMG','0800','FG'])) ===
     JSON.stringify(['5000','BR']),
  'NOAA TEMPO/BECMG/RMK cut');
// Fog baseline: delivered-only guard burn, rain keeps
// episode, re-alert refreshes the 6h window.
const fb = o => w.fogBaselinePure({ fogEvaluated: true,
  fogState: 3, prevFogState: 2, prevCode: 45,
  prevFogAlertAt: 0, fogDelivered: false, now, ...o });
let r = fb({ fogDelivered: true });
ok(r.fogState === 3 && r.fogAlertAt === now,
  'fog baseline delivered burns guard at now');
r = fb({});
ok(r.fogState === 2 && r.fogAlertAt === undefined,
  'fog baseline undelivered stores likely, guard free');
r = fb({ prevFogAlertAt: now - H });
ok(r.fogState === 3 && r.fogAlertAt === now - H,
  'fog baseline recent alert keeps confirmed');
r = fb({ fogDelivered: true, prevFogAlertAt: now - 7 * H });
ok(r.fogAlertAt === now,
  'fog baseline re-alert refreshes window');
r = fb({ fogEvaluated: false, fogState: 0,
  prevFogState: 3, prevFogAlertAt: now - H });
ok(r.fogState === 3 && r.fogAlertAt === now - H,
  'fog baseline rain check keeps episode');
r = fb({ fogEvaluated: false, fogState: 0,
  prevFogState: null, prevCode: 45,
  prevFogAlertAt: now - H });
ok(r.fogState === 3, 'fog baseline rain keeps legacy code45');
r = fb({ fogState: -1, prevFogState: 3,
  prevFogAlertAt: now - H });
ok(r.fogState === -1 && r.fogAlertAt === undefined,
  'fog baseline clear ends episode');
r = fb({ fogState: 0, prevFogState: 3, prevFogAlertAt: now - H });
ok(r.fogState === 0 && r.fogAlertAt === now - H,
  'fog baseline unknown dip keeps guard');
r = fb({ fogState: 1, prevFogState: 3, prevFogAlertAt: now - H });
ok(r.fogState === 1 && r.fogAlertAt === now - H,
  'fog baseline possible dip keeps guard');
r = w.secondaryBaselineKeep(
  { fogState: 2, fogAlertAt: now - H }, 'hold');
ok(r.fogState === 2 && r.fogAlertAt === now - H,
  'secondary keep carries fogAlertAt');
// Legacy baseline code45, no fogAlertAt: guard seeded
// from baseline write time, no duplicate next check.
r = fb({ prevFogState: null, prevCode: 45,
  prevFogAlertAt: 0, prevBaselineAt: now - H });
ok(r.fogState === 3 && r.fogAlertAt === now - H,
  'fog baseline legacy code45 seeds guard');
r = fb({ fogState: 2, prevFogState: null, prevCode: 45,
  prevFogAlertAt: 0, prevBaselineAt: now - H });
ok(r.fogAlertAt === now - H,
  'fog baseline legacy likely dip keeps seeded guard');
// Continuous confirmed fog >6h: state stays 3 and no
// duplicate alert (server/app parity).
{
  let st = 2, at = 0, alerts = 0;
  for (let m = 0; m <= 480; m += 30) {
    const t = now + m * 60 * 1000;
    const due = w.fogAlertDuePure(true, true, st, 45, at, t);
    if (due) alerts++;
    const b = w.fogBaselinePure({ fogEvaluated: true,
      fogState: 3, prevFogState: st, prevCode: 45,
      prevFogAlertAt: at, prevBaselineAt: t - 30 * 60 * 1000,
      fogDelivered: due, now: t });
    st = b.fogState; at = b.fogAlertAt || 0;
  }
  ok(alerts === 1 && st === 3,
    'continuous confirmed fog >6h alerts once');
}
// Long gap: baseline >45 min old, sev2 fog pool-dropped
// undelivered. Storing 3 lost the alert forever; store
// likely (2) so next recent check alerts once (app parity).
r = fb({ prevFogState: 3, prevFogAlertAt: now - 7 * H,
  prevBaselineAt: now - 2 * H });
ok(r.fogState === 2 && r.fogAlertAt === now - 7 * H,
  'fog baseline long gap stores likely, alert not lost');
ok(w.fogAlertDuePure(true, true, r.fogState, 45,
    r.fogAlertAt, now + 30 * 60 * 1000) === true,
  'fog alert due on next recent check after long gap');
r = fb({ prevFogState: 3, prevFogAlertAt: now - H,
  prevBaselineAt: now - 2 * H });
ok(r.fogState === 3,
  'fog baseline long gap recent alert keeps confirmed');
r = fb({ prevFogState: 3, prevFogAlertAt: now - 7 * H,
  prevBaselineAt: now - 30 * 60 * 1000 });
ok(r.fogState === 3,
  'fog baseline recent baseline continuous keeps confirmed');
r = fb({ prevFogState: null, prevCode: 45,
  prevFogAlertAt: 0, prevBaselineAt: now - 7 * H });
ok(r.fogState === 2 && r.fogAlertAt === now - 7 * H,
  'fog baseline legacy long gap stores likely seeded');
r = fb({ fogState: -1, prevFogState: null, prevCode: 45,
  prevFogAlertAt: 0, prevBaselineAt: now - H });
ok(r.fogState === -1 && r.fogAlertAt === undefined,
  'fog baseline legacy clear resets guard');
r = w.secondaryBaselineKeep(
  { code: 45, at: now - H }, 'hold');
ok(r.fogState === 3 && r.fogAlertAt === now - H,
  'secondary keep seeds legacy fog guard');
// Seed ONLY null/3: a likely (2) episode never alerted,
// seeding would suppress its first confirmed alert.
r = w.secondaryBaselineKeep(
  { code: 45, fogState: 2, at: now - H }, 'hold');
ok(r.fogState === 2 && r.fogAlertAt === undefined,
  'secondary keep does not seed likely episode');
r = w.secondaryBaselineKeep(
  { code: 45, fogState: 3, at: now - H }, 'hold');
ok(r.fogState === 3 && r.fogAlertAt === now - H,
  'secondary keep seeds confirmed episode');
r = fb({ prevFogState: null, prevCode: 48,
  prevFogAlertAt: 0, prevBaselineAt: now - H });
ok(r.fogState === 3 && r.fogAlertAt === now - H &&
  w.fogAlertDuePure(true, true, null, 48, 0, now) === false,
  'fog baseline legacy code48 seeds guard, no duplicate');
r = w.secondaryBaselineKeep(
  { code: 48, at: now - H }, 'hold');
ok(r.fogState === 3 && r.fogAlertAt === now - H &&
  r.fogBaselineAt === now - H,
  'secondary keep seeds legacy code48 fog guard');
r = w.secondaryBaselineKeep(
  { code: 45, fogState: 1, at: now - H }, 'hold');
ok(r.fogState === 1 && r.fogAlertAt === undefined,
  'secondary keep does not seed possible episode');
// Secondary rewrite must not refresh fog recency: legacy
// 7h-old baseline through secondary still stores likely
// on return to primary (long-gap alert not lost).
r = w.secondaryBaselineKeep(
  { code: 45, at: now - 7 * H }, 'hold');
ok(r.fogBaselineAt === now - 7 * H,
  'secondary keep preserves fog baseline age');
r = fb({ prevFogState: r.fogState, prevCode: 45,
  prevFogAlertAt: r.fogAlertAt,
  prevBaselineAt: r.fogBaselineAt,
  prevFogBaselineAt: r.fogBaselineAt });
ok(r.fogState === 2 && r.fogBaselineAt === now,
  'secondary long-gap return stores likely, alert due next');
pick = w.bmdPickPure([
  { d: 8, visM: -1, visRep: 0, cloud: 100,
    cloudRep: now - 10 * M, fogDesc: 0, pwRep: 0,
    id: 'nearcloud' },
  { d: 55, visM: 500, visRep: now - 10 * M, cloud: 100,
    cloudRep: now - 10 * M, fogDesc: 2,
    pwRep: now - 10 * M, id: 'farfog' }], now);
ok(pick && pick.id === 'nearcloud',
  'BMD zero-weight far fog does not shadow near cloud');
ok(w.googleVisMetersPure(2.5, 'KILOMETERS') === 2500 &&
   Math.abs(w.googleVisMetersPure(2, 'MILES') - 3218.68) < 0.01 &&
   w.googleVisMetersPure(800, 'METERS') === 800 &&
   w.googleVisMetersPure(800, 'miles') === -1 &&
   w.googleVisMetersPure(800, '') === -1 &&
   w.googleVisMetersPure(800, undefined) === -1 &&
   w.googleVisMetersPure(-1, 'KILOMETERS') === -1,
  'JS google visibility unit explicit only (app parity)');
ok(w.metarVisibM('1 2') === -1 &&
   w.metarVisibM('1/2/3') === -1 &&
   w.metarVisibM('1 -1/2') === -1 &&
   w.metarVisibM('/2') === -1 && w.metarVisibM('0x10') === -1 &&
   w.metarPhenom(['++FG']) === 2,
  'METAR invalid vis/phenom parse parity');

// Equal-obsTime METAR duplicates merge deterministically
// in either JSON order; conflicting temp -> null.
{
  const a = { id: 'VGHS', distKm: 8, obsMs: now - 10 * M,
    visM: 5000, phenom: 0, cloudPct: 0, tempC: 20 };
  const b = { id: 'VGHS', distKm: 9, obsMs: now - 10 * M,
    visM: 500, phenom: 2, cloudPct: 100, tempC: 21 };
  const m1 = w.metarMergePure(a, b);
  const m2 = w.metarMergePure(b, a);
  ok(m1.visM === 500 && m1.phenom === 2 &&
     m1.cloudPct === 100 && m1.distKm === 9 &&
     m1.tempC === null &&
     JSON.stringify({ ...m1, o: 0 }) ===
       JSON.stringify({ ...m2, o: 0 }),
    'METAR equal-obs duplicate merge order-free');
  ok(w.metarMergePure(a,
      { ...a, obsMs: now - 5 * M, visM: 9000 }).visM === 9000,
    'METAR newer obs wins outright');
  ok(w.metarMergePure(m1, a).tempC === null &&
     w.metarMergePure(a, m1).tempC === null,
    'METAR temp conflict sentinel survives third duplicate');
  const pairRow = (temp, obsMin) => ({ icaoId: 'VGHS',
    lat: 23.84, lon: 90.4, temp,
    obsTime: now / 1000 - obsMin * 60 });
  const pp1 = w.metarPairPick(
    [pairRow(24, 10), pairRow(20, 10), pairRow(20, 70)],
    23.8, 90.4);
  const pp2 = w.metarPairPick(
    [pairRow(20, 70), pairRow(20, 10), pairRow(24, 10)],
    23.8, 90.4);
  ok(pp1.tempC === null && pp2.tempC === null &&
     pp1.prevTemp === 20 && pp2.prevTemp === 20,
    'METAR pair latest temp conflict null order-free');
  const pp3 = w.metarPairPick(
    [pairRow(20, 10), pairRow(24, 70), pairRow(20, 70)],
    23.8, 90.4);
  ok(pp3.tempC === 20 && pp3.prevTemp === undefined &&
     pp3.prevObsMs === undefined,
    'METAR pair prev temp conflict unknown');
}
// Equal tier+distance station pick is order-free.
{
  const clear = { distKm: 8, obsMs: now - 10 * M,
    visM: 5000, phenom: 0, cloudPct: 0, id: 'AAA' };
  const fog = { distKm: 8, obsMs: now - 10 * M,
    visM: 500, phenom: 2, cloudPct: 100, id: 'BBB' };
  ok(w.metarPickPure([clear, fog], now).id === 'BBB' &&
     w.metarPickPure([fog, clear], now).id === 'BBB',
    'METAR equal-distance pick order-free');
  const bc = { d: 8, visM: 5000, visRep: now - 10 * M,
    fogDesc: 0, pwRep: now - 10 * M, cloud: 0,
    cloudRep: now - 10 * M, id: 'AAA' };
  const bf = { d: 8, visM: 500, visRep: now - 10 * M,
    fogDesc: 2, pwRep: now - 10 * M, cloud: 100,
    cloudRep: now - 10 * M, id: 'BBB' };
  ok(w.bmdPickPure([bc, bf], now).id === 'BBB' &&
     w.bmdPickPure([bf, bc], now).id === 'BBB',
    'BMD equal-distance pick order-free');
}
ok(w.metarVisibM('1 1 1/2') === -1 &&
   w.metarVisibM('1/2 1/2') === -1 &&
   w.metarVisibM('1 3/2') === -1 &&
   w.metarVisibM('3/2') === -1 &&
   w.metarVisibM('1.5/2') === -1 &&
   w.metarVisibM('1/2+') === -1 &&
   Math.abs(w.metarVisibM('2/2') - 1609.34) < 0.01,
  'METAR fraction strict shape parity');

// ---- Java parity: same vectors, real WeatherEngine ----
const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const home = process.env.HOME || '';
const javaHome = process.env.JAVA_HOME ||
  join(home, 'workspace/tools/jdk-17.0.21.1+2');
const javac = existsSync(join(javaHome, 'bin/javac'))
  ? join(javaHome, 'bin/javac') : 'javac';
const javaBin = existsSync(join(javaHome, 'bin/java'))
  ? join(javaHome, 'bin/java') : 'java';
const ajar = join(home,
  'workspace/tools/android-sdk/platforms/android-34/android.jar');
try {
  if (!existsSync(ajar)) throw new Error('android.jar missing');
  const tmp = mkdtempSync(join(tmpdir(), 'fogsky-'));
  const genDir = join(tmp, 'gen/com/asif/abohawa');
  execFileSync('mkdir', ['-p', genDir, join(tmp, 'classes')]);
  writeFileSync(join(genDir, 'R.java'),
    'package com.asif.abohawa;\n' +
    'public final class R{ public static final class drawable{' +
    ' public static final int ic_launcher=1;' +
    ' public static final int calendar_base=3;' +
    ' public static final int ic_notif_emerg_thunder=10;' +
    ' public static final int ic_notif_lightning=11;' +
    ' public static final int ic_notif_thunderstorm=12;' +
    ' public static final int ic_notif_heavy_rain=13;' +
    ' public static final int ic_notif_dense_fog=14;' +
    ' public static final int ic_notif_strong_wind=15;' +
    ' public static final int ic_notif_extreme_heat=16;' +
    ' public static final int ic_notif_bad_air=17;' +
    ' public static final int ic_notif_rain_stopped=18;' +
    ' public static final int ic_notif_rain_coming=19;' +
    ' public static final int ic_notif_temp_falling=20;' +
    ' public static final int ic_notif_full_moon=21;' +
    ' public static final int ic_notif_reminder=22;' +
    ' public static final int ic_notif_update=23;' +
    ' public static final int ic_notif_new_moon=24; }' +
    ' public static final class raw{' +
    ' public static final int alert_tone=2; } }\n');
  writeFileSync(join(genDir, 'FogSkyDriver.java'),
    'package com.asif.abohawa;\n' +
    'import java.nio.file.*;\n' +
    'public class FogSkyDriver{\n' +
    ' public static void main(String[] a)throws Exception{\n' +
    '  for(String line:Files.readAllLines(Paths.get(a[0]))){\n' +
    '   if(line.length()==0)continue;\n' +
    '   String[] p=line.split("\\\\|",-1);\n' +
    '   int prev=Integer.parseInt(p[1]);\n' +
    '   String[] ls=p[2].split(",");\n' +
    '   double[] local=new double[ls.length];\n' +
    '   for(int i=0;i<ls.length;i++)' +
    'local[i]=Double.parseDouble(ls[i]);\n' +
    '   double[][] ev;\n' +
    '   if(p[3].length()==0)ev=new double[0][];\n' +
    '   else{String[] rs=p[3].split(";");' +
    'ev=new double[rs.length][];\n' +
    '    for(int i=0;i<rs.length;i++){String[] cs=rs[i].split(",");' +
    'ev[i]=new double[cs.length];\n' +
    '     for(int k=0;k<cs.length;k++)' +
    'ev[i][k]=Double.parseDouble(cs[k]);}}\n' +
    '   double[] r=WeatherEngine.fogSkyPure(ev,local,' +
    now + 'L,prev);\n' +
    '   System.out.println(p[0]+"|"+r[0]+"|"+r[1]+"|"+r[2]' +
    '+"|"+r[3]+"|"+r[4]);\n' +
    '  }\n' +
    '  long n=' + now + 'L,H=3600000L;\n' +
    '  System.out.println("HELD|dip-live|"+WeatherEngine.fogAlertCreatePure(true,true,2,45,0,0,n-2*H,true,n));\n' +
    '  System.out.println("HELD|dip-nolive|"+WeatherEngine.fogAlertCreatePure(true,true,2,45,0,0,n-2*H,false,n));\n' +
    '  System.out.println("HELD|expire|"+WeatherEngine.fogAlertCreatePure(true,true,3,45,0,0,n-4*H,false,n));\n' +
    '  System.out.println("HELD|expire-live|"+WeatherEngine.fogAlertCreatePure(true,true,3,45,0,0,n-4*H,true,n));\n' +
    '  System.out.println("HELD|delivered|"+WeatherEngine.fogAlertCreatePure(true,true,3,45,n-H,0,n-4*H,false,n));\n' +
    '  System.out.println("HELD|first-live|"+WeatherEngine.fogAlertCreatePure(true,false,-99,-1,0,0,0,true,n));\n' +
    '  System.out.println("DUE|possible-dip|"+WeatherEngine.fogAlertDuePure(true,true,1,3,n-H,n));\n' +
    '  System.out.println("DUE|unknown-dip|"+WeatherEngine.fogAlertDuePure(true,true,0,3,n-H,n));\n' +
    '  System.out.println("DUE|clear|"+WeatherEngine.fogAlertDuePure(true,true,-1,0,n-H,n));\n' +
    '  System.out.println("DUE|legacy|"+WeatherEngine.fogAlertDuePure(true,true,-99,45,0,n));\n' +
    '  System.out.println("DUE|legacy48|"+WeatherEngine.fogAlertDuePure(true,true,-99,48,0,n));\n' +
    '  System.out.println("BURN|space-sep|"+PendingAlerts.burnKeysPure("fog:2 wind:3","rain",3));\n' +
    '  System.out.println("GUARD|space-sep|"+WeatherEngine.guardUnionPure("fog wind","rain","","",""));\n' +
    '  System.out.println("STORE|rain-gap|"+WeatherEngine.fogStoreStatePure(3,3,n-10*H,false,false,false,n));\n' +
    '  System.out.println("STORE|continuous|"+WeatherEngine.fogStoreStatePure(3,3,n-30*60000L,false,false,false,n));\n' +
    '  System.out.println("STORE|recent-alert|"+WeatherEngine.fogStoreStatePure(3,3,n-10*H,false,true,false,n));\n' +
    '  System.out.println("STORE|first-undelivered|"+WeatherEngine.fogStoreStatePure(3,2,n-30*60000L,false,false,false,n));\n' +
    '  System.out.println("STORE|legacy-continuous|"+WeatherEngine.fogStoreStatePure(3,3,n-30*60000L,false,false,false,n));\n' +
    '  System.out.println("STORE|legacy-longgap|"+WeatherEngine.fogStoreStatePure(3,3,n-10*H,false,false,false,n));\n' +
    '  System.out.println("BURN|explicit-wins|"+PendingAlerts.burnKeysPure("fog:2","fog,wind:3",3));\n' +
    '  System.out.println("BURN|bare-bundle|"+PendingAlerts.burnKeysPure("","fog,wind",3));\n' +
    '  System.out.println("BURN|empty|["+PendingAlerts.burnKeysPure("","",3)+"]");\n' +
    '  System.out.println("BURN|max-explicit|"+PendingAlerts.burnKeysPure("fog:2","fog:3",1));\n' +
    '  System.out.println("BURN|fog-now|"+PendingAlerts.burnKeysPure("fog_now:2","fog",3));\n' +
    '  System.out.println("BURN|bare-clamp-hi|"+PendingAlerts.burnKeysPure("","fog,wind",99));\n' +
    '  System.out.println("BURN|bare-clamp-lo|"+PendingAlerts.burnKeysPure("","fog",0));\n' +
    '  System.out.println("VIS|frac-ok|"+WeatherEngine.metarVisibM("1/2"));\n' +
    '  System.out.println("VIS|frac-mixed|"+WeatherEngine.metarVisibM("1 1/2"));\n' +
    '  System.out.println("VIS|frac-bad3|"+WeatherEngine.metarVisibM("1/2/3"));\n' +
    '  System.out.println("VIS|frac-neg|"+WeatherEngine.metarVisibM("1 -1/2"));\n' +
    '  System.out.println("VIS|frac-zero-den|"+WeatherEngine.metarVisibM("1/0"));\n' +
    '  System.out.println("VIS|sci|"+WeatherEngine.metarVisibM("1e2"));\n' +
    '  System.out.println("VIS|space|"+WeatherEngine.metarVisibM("1 2"));\n' +
    '  System.out.println("VIS|frac-multi|"+WeatherEngine.metarVisibM("1 1 1/2"));\n' +
    '  System.out.println("VIS|frac-two|"+WeatherEngine.metarVisibM("1/2 1/2"));\n' +
    '  System.out.println("VIS|frac-improper|"+WeatherEngine.metarVisibM("1 3/2"));\n' +
    '  System.out.println("VIS|frac-plus|"+WeatherEngine.metarVisibM("1/2+"));\n' +
    '  System.out.println("BURN|explicit-clamp|"+PendingAlerts.burnKeysPure("fog:99","wind:0",2));\n' +
    '  System.out.println("BURN|negative-sev|"+PendingAlerts.burnKeysPure("fog:-1","wind",3));\n' +
    '  System.out.println("CLOUD|vv|"+WeatherEngine.metarCloudPct("VV"));\n' +
    '  System.out.println("GUNIT|km|"+WeatherEngine.googleVisMetersPure(2.5,"KILOMETERS"));\n' +
    '  System.out.println("GUNIT|mi|"+WeatherEngine.googleVisMetersPure(2,"MILES"));\n' +
    '  System.out.println("GUNIT|m|"+WeatherEngine.googleVisMetersPure(800,"METERS"));\n' +
    '  System.out.println("GUNIT|lower|"+WeatherEngine.googleVisMetersPure(800,"miles"));\n' +
    '  System.out.println("GUNIT|missing|"+WeatherEngine.googleVisMetersPure(800,""));\n' +
    '  System.out.println("GUNIT|neg|"+WeatherEngine.googleVisMetersPure(-1,"KILOMETERS"));\n' +
    '  System.out.println("GOOGLE|retry-blocked|"+WeatherEngine.googleRetryBlockedPure(n,n+900000L,false));\n' +
    '  System.out.println("GOOGLE|retry-force|"+WeatherEngine.googleRetryBlockedPure(n,n+900000L,true));\n' +
    '  System.out.println("GOOGLE|retry-expired|"+WeatherEngine.googleRetryBlockedPure(n,n-1,false));\n' +
    '  System.out.println("GOOGLE|obs-missing|"+WeatherEngine.googleObsUsablePure(0,n));\n' +
    '  System.out.println("GOOGLE|obs-stale|"+WeatherEngine.googleObsUsablePure(n-80*60000L,n));\n' +
    '  System.out.println("GOOGLE|obs-fresh|"+WeatherEngine.googleObsUsablePure(n-10*60000L,n));\n' +
    '  String gm=WeatherEngine.googleRetryMapPure("",23.5,90.5,n,n+900000L);\n' +
    '  gm=WeatherEngine.googleRetryMapPure(gm,24.5,91.5,n,n+900000L);\n' +
    '  System.out.println("GOOGLE|place-a-blocked|"+WeatherEngine.googleRetryBlockedForPlacePure(gm,23.5,90.5,n,false));\n' +
    '  System.out.println("GOOGLE|place-c-free|"+WeatherEngine.googleRetryBlockedForPlacePure(gm,25.5,92.5,n,false));\n' +
    '  gm=WeatherEngine.googleRetryMapPure(gm,24.5,91.5,n,0);\n' +
    '  System.out.println("GOOGLE|place-a-kept|"+WeatherEngine.googleRetryBlockedForPlacePure(gm,23.5,90.5,n,false));\n' +
    '  System.out.println("GOOGLE|place-b-cleared|"+WeatherEngine.googleRetryBlockedForPlacePure(gm,24.5,91.5,n,false));\n' +
    '  System.out.println("BMD|fog|"+WeatherEngine.bmdFogPhenomPure("FOG OR ICE FOG, SKY INVISIBLE"));\n' +
    '  System.out.println("BMD|shallow|"+WeatherEngine.bmdFogPhenomPure("FOG OR ICE FOG IN PATCHES"));\n' +
    '  System.out.println("BMD|mist|"+WeatherEngine.bmdFogPhenomPure("FOG OR ICE FOG"));\n' +
    ' }\n}\n');
  const num = v => String(v);
  const lines = V.map(([name, rows, local, prevSky]) =>
    name + '|' + prevSky + '|' + local.map(num).join(',') +
    '|' + rows.map(r => [
      r[0], r[1], now - r[2] * M, r[3], r[4], r[5],
      now - (r[6] != null ? r[6] : r[2]) * M,
      now - (r[7] != null ? r[7] : r[2]) * M,
      now - (r[8] != null ? r[8] : r[2]) * M,
      r[9] != null ? r[9] : r[1],
    ].map(num).join(',')).join(';'));
  const vecFile = join(tmp, 'vectors.txt');
  writeFileSync(vecFile, lines.join('\n') + '\n');
  const srcDir = join(root, 'android/src/com/asif/abohawa');
  const sources = readdirSync(srcDir)
    .filter(f => f.endsWith('.java'))
    .map(f => join(srcDir, f));
  sources.push(join(genDir, 'R.java'),
    join(genDir, 'FogSkyDriver.java'));
  execFileSync(javac, ['-encoding', 'UTF-8', '-source', '8',
    '-target', '8', '-bootclasspath', ajar,
    '-d', join(tmp, 'classes'), ...sources],
    { stdio: ['ignore', 'pipe', 'pipe'] });
  const out = execFileSync(javaBin,
    ['-cp', ajar + ':' + join(tmp, 'classes'),
     'com.asif.abohawa.FogSkyDriver', vecFile],
    { encoding: 'utf8' });
  const allRows = out.trim().split('\n')
    .map(l => l.split('|'));
  const held = Object.fromEntries(allRows
    .filter(r => r[0] === 'HELD').map(r => [r[1], r[2]]));
  ok(held['dip-live'] === 'false',
    'JAVA held dip live queued no duplicate');
  ok(held['dip-nolive'] === 'true',
    'JAVA held dip no live copy due');
  ok(held['expire'] === 'true',
    'JAVA held expired re-due');
  ok(held['expire-live'] === 'false',
    'JAVA held expired but live copy no duplicate');
  ok(held['delivered'] === 'false',
    'JAVA held delivered burns guard');
  ok(held['first-live'] === 'false',
    'JAVA live queued fog blocks first duplicate');
  const due = Object.fromEntries(allRows
    .filter(r => r[0] === 'DUE').map(r => [r[1], r[2]]));
  ok(due['possible-dip'] === 'false',
    'JAVA fog possible dip no duplicate');
  ok(due['unknown-dip'] === 'false',
    'JAVA fog unknown dip no duplicate');
  ok(due['clear'] === 'true',
    'JAVA fog after clear due');
  ok(due['legacy'] === 'false',
    'JAVA fog legacy code45 first check no duplicate');
  ok(due['legacy48'] === 'false',
    'JAVA fog legacy code48 first check no duplicate');
  const guardRows = Object.fromEntries(allRows
    .filter(r => r[0] === 'GUARD').map(r => [r[1], r[2]]));
  ok(guardRows['space-sep'] === 'fog,wind,rain',
    'JAVA guardUnion space separator parity');
  const store = Object.fromEntries(allRows
    .filter(r => r[0] === 'STORE').map(r => [r[1], r[2]]));
  ok(store['rain-gap'] === '2',
    'JAVA fog long rain gap stores likely, re-alert due');
  ok(store['continuous'] === '3',
    'JAVA fog continuous stores confirmed');
  ok(store['recent-alert'] === '3',
    'JAVA fog recent alert keeps confirmed');
  ok(store['first-undelivered'] === '2',
    'JAVA fog first undelivered stores likely');
  ok(store['legacy-continuous'] === '3',
    'JAVA fog legacy continuous no upgrade duplicate');
  ok(store['legacy-longgap'] === '2',
    'JAVA fog legacy long gap stores likely');
  const burn = Object.fromEntries(allRows
    .filter(r => r[0] === 'BURN').map(r => [r[1], r[2]]));
  ok(burn['explicit-wins'] === 'fog:2,wind:3',
    'JAVA burn explicit sev wins over bare bundle sev');
  ok(burn['bare-bundle'] === 'fog:3,wind:3',
    'JAVA burn bare keys at bundle sev');
  ok(burn['empty'] === '[]',
    'JAVA burn empty union is empty (dead check fixed)');
  ok(burn['max-explicit'] === 'fog:3',
    'JAVA burn explicit duplicates keep highest');
  ok(burn['fog-now'] === 'fog:2',
    'JAVA burn fog_now normalizes, explicit wins');
  ok(burn['explicit-clamp'] === 'fog:3,wind:1' &&
     burn['bare-clamp-hi'] === 'fog:3,wind:3' &&
     burn['bare-clamp-lo'] === 'fog:1',
    'JAVA burn bare bundle sev clamped 1..3');
  ok(burn['space-sep'] === 'fog:2,wind:3,rain:3',
    'JAVA burn space separator parity');
  ok(burn['negative-sev'] === 'fog:1,wind:3',
    'JAVA burn negative explicit sev clamps to 1, not bundle');
  const cloudRows = Object.fromEntries(allRows
    .filter(r => r[0] === 'CLOUD').map(r => [r[1], r[2]]));
  ok(cloudRows['vv'] === '100.0',
    'JAVA METAR VV vertical visibility is 100% cloud');
  const vis = Object.fromEntries(allRows
    .filter(r => r[0] === 'VIS').map(r => [r[1], r[2]]));
  ok(Math.abs(Number(vis['frac-ok']) - 804.67) < 1 &&
     Math.abs(Number(vis['frac-mixed']) - 2414.01) < 1 &&
     vis['frac-bad3'] === '-1.0' &&
     vis['frac-neg'] === '-1.0' &&
     vis['frac-zero-den'] === '-1.0' &&
     vis['sci'] === '-1.0' && vis['space'] === '-1.0' &&
     vis['frac-multi'] === '-1.0' &&
     vis['frac-two'] === '-1.0' &&
     vis['frac-improper'] === '-1.0' &&
     vis['frac-plus'] === '-1.0',
    'JAVA metarVisibM fraction validation parity');
  const gunit = Object.fromEntries(allRows
    .filter(r => r[0] === 'GUNIT').map(r => [r[1], r[2]]));
  ok(gunit['km'] === '2500.0' &&
     Math.abs(Number(gunit['mi']) - 3218.68) < 0.01 &&
     gunit['m'] === '800.0' && gunit['lower'] === '-1.0' &&
     gunit['missing'] === '-1.0' && gunit['neg'] === '-1.0',
    'JAVA google visibility unit explicit only');
  const goog = Object.fromEntries(allRows
    .filter(r => r[0] === 'GOOGLE').map(r => [r[1], r[2]]));
  ok(goog['retry-blocked'] === 'true',
    'JAVA google stale-obs cooldown blocks refetch');
  ok(goog['retry-force'] === 'false',
    'JAVA google force bypasses cooldown');
  ok(goog['retry-expired'] === 'false',
    'JAVA google cooldown expiry refetches');
  ok(goog['obs-missing'] === 'false' &&
     goog['obs-stale'] === 'false' &&
     goog['obs-fresh'] === 'true',
    'JAVA google obs usable missing/stale/fresh');
  ok(goog['place-a-blocked'] === 'true' &&
     goog['place-c-free'] === 'false' &&
     goog['place-a-kept'] === 'true' &&
     goog['place-b-cleared'] === 'false',
    'JAVA google cooldown per-place survives other place');
  const bmd = Object.fromEntries(allRows
    .filter(r => r[0] === 'BMD').map(r => [r[1], r[2]]));
  ok(bmd['fog'] === '2' && bmd['shallow'] === '1' &&
     bmd['mist'] === '0',
    'JAVA BMD fog phenom exact/partial/none');
  const javaRows = allRows.filter(r =>
    r[0] !== 'HELD' && r[0] !== 'DUE' && r[0] !== 'STORE' &&
    r[0] !== 'BURN' && r[0] !== 'GOOGLE' && r[0] !== 'BMD' &&
    r[0] !== 'GUARD' && r[0] !== 'VIS' && r[0] !== 'GUNIT' && r[0] !== 'CLOUD');
  if (javaRows.length !== V.length)
    throw new Error('java rows ' + javaRows.length +
      ' != vectors ' + V.length);
  V.forEach(([name], i) => {
    const j = javaRows[i], r = jsResults[i];
    const good = j[0] === name &&
      +j[1] === r.state &&
      Math.abs(+j[2] - r.score) < 1e-9 &&
      +j[3] === r.sky && +j[4] === r.visM &&
      +j[5] === r.visSource;
    ok(good, 'JAVA parity ' + name +
      (good ? '' : ' java[state ' + j[1] + ' score ' + j[2] +
        ' sky ' + j[3] + ' vis ' + j[4] + '/' + j[5] +
        '] js[state ' + r.state + ' score ' + r.score +
        ' sky ' + r.sky + ' vis ' + r.visM + '/' +
        r.visSource + ']'));
  });
} catch (e) {
  const detail = (e.stderr ? String(e.stderr) : '') ||
    e.message;
  ok(false, 'JAVA parity driver: ' +
    detail.split('\n').slice(0, 5).join(' / '));
}
console.log(fails ? 'FOG_SKY_FAILED ' + fails : 'FOG_SKY_OK');
process.exit(fails ? 1 : 0);
