// Step 2 server pure helpers: AQI/lightning unknown
// guards, expired replace row, cancel decision.
import * as w from '../server-push/worker/src/index.js';
let fails = 0;
const ok = (c, n) => { console.log((c ? 'PASS ' : 'FAIL ') + n); if (!c) fails++; };

// AQI known: fresh ok / cached ok; failed or stale-old unknown.
ok(w.step2AqiKnown(180, 'ok', 0, 15), 'step2 aqi fresh known');
ok(w.step2AqiKnown(120, 'ok', 14, 15), 'step2 aqi cached known');
ok(!w.step2AqiKnown(null, 'degraded:backoff:no-data', null, 15),
  'step2 aqi failed unknown');
ok(!w.step2AqiKnown(-1, 'ok', 0, 15), 'step2 aqi missing unknown');
ok(w.step2AqiKnown(120, 'degraded:backoff:stale10m', 10, 15),
  'step2 aqi stale within ttl known');
ok(!w.step2AqiKnown(120, 'degraded:backoff:stale20m', 20, 15),
  'step2 aqi stale beyond ttl unknown');
ok(!w.step2AqiKnown(120, 'degraded:backoff:stale90m', 90, 60),
  'step2 aqi night stale beyond ttl unknown');

// Lightning known: poll none / recent none / gated clear;
// throttled after strike, degraded, unconfigured unknown.
ok(w.step2LightningKnown('polled/none'), 'step2 lightning poll none known');
ok(w.step2LightningKnown('throttled:none'), 'step2 lightning recent none known');
ok(w.step2LightningKnown('gated'), 'step2 lightning gated known');
ok(w.step2LightningKnown('alert'), 'step2 lightning alert known');
ok(!w.step2LightningKnown('throttled:recent-poll'),
  'step2 lightning throttled after strike unknown');
ok(!w.step2LightningKnown('degraded:fetch-failed'),
  'step2 lightning degraded unknown');
ok(!w.step2LightningKnown(undefined),
  'step2 lightning unconfigured unknown');

// Expired replace row replaces nothing (old row not acked).
ok(w.pendingRowLive(2000, 1000), 'step2 pending row live');
ok(!w.pendingRowLive(1000, 1000), 'step2 pending row expired at now');
ok(!w.pendingRowLive(500, 1000), 'step2 pending row expired past');
ok(!w.pendingRowLive(0, 1000), 'step2 pending row no expiry not live');

// Cancel decision still needs 2 clear checks.
ok(w.step2Decision(['aqi'], 2, {}, 1) === '',
  'step2 aqi one clear stays');
ok(w.step2Decision(['aqi'], 2, {}, 2) === 'cancel',
  'step2 aqi two clear cancels');
ok(w.step2Decision(['aqi'], 2, { aqi: 2 }, 2) === '',
  'step2 aqi danger stays');

// Issue 2/5: cancel/update rows never superseded by a
// newer normal row, and never supersede one either.
const cancelRow = { alertId: 'c1', action: 'cancel', sev: 2,
  hazard: 'bad_air', title: '', key: 'aqi', keys: 'aqi',
  createdAt: 1000 };
const newerNormal = { alertId: 'n2', action: '', sev: 2,
  hazard: 'bad_air', title: 'Bad air', key: 'aqi',
  keys: 'aqi', createdAt: 2000 };
ok(!w.supersededNormal(cancelRow, [cancelRow, newerNormal]),
  'step2 cancel row not superseded by newer sev2');
const updRow = { ...cancelRow, alertId: 'u1',
  action: 'update' };
ok(!w.supersededNormal(updRow, [updRow, newerNormal]),
  'step2 update row not superseded by newer sev2');
const olderNormal = { ...newerNormal, alertId: 'n1',
  createdAt: 1000 };
ok(w.supersededNormal(olderNormal, [olderNormal, newerNormal]),
  'step2 older normal still superseded (control)');
ok(!w.supersededNormal(olderNormal,
  [olderNormal, { ...updRow, createdAt: 2000 }]),
  'step2 update row does not supersede normal row');

// Issue 12: eviction never drops cancel/update rows.
const many = Array.from({ length: 25 }, (_, i) => ({
  alertId: 'r' + i, sev: 1, createdAt: i, action: '' }));
many.push({ alertId: 'cx', sev: 1, createdAt: 0,
  action: 'cancel' });
const evict = w.pendingEvictIds(many);
ok(!evict.includes('cx') && evict.length === 6,
  'step2 eviction protects cancel row');

// Issue 4: unknown partial danger blocks downgrade/cancel,
// never escalation.
ok(w.step2UnknownBlocks(['lightning', 'thunder'], 3,
  { thunder: 2 }, new Set(['lightning'])),
  'step2 unknown lightning blocks sev3->sev2 downgrade');
ok(w.step2UnknownBlocks(['aqi'], 2, {}, new Set(['aqi'])),
  'step2 unknown aqi blocks cancel');
ok(!w.step2UnknownBlocks(['lightning', 'thunder'], 2,
  { thunder: 3 }, new Set(['lightning'])),
  'step2 unknown does not block escalation');
ok(!w.step2UnknownBlocks(['thunder'], 3, { thunder: 2 },
  new Set(['lightning'])),
  'step2 unrelated unknown does not block');

// Issue 6: tier known only inside TTL (rainbow/fog).
// Age beats status: "ok" cache older than the current
// ttl (ttl shrank calm->hint) is unknown, never fresh.
ok(w.step2TierKnown('ok', 9, 10), 'step2 tier ok fresh known');
ok(!w.step2TierKnown('ok', 40, 15),
  'defer rainbow ok-status 40m old unknown');
ok(!w.step2TierKnown('ok', 99, 10),
  'defer tier ok beyond ttl unknown');
ok(w.step2TierKnown('degraded:backoff:stale8m', 8, 10),
  'step2 tier stale within ttl known');
ok(!w.step2TierKnown('degraded:backoff:stale30m', 30, 10),
  'step2 tier stale beyond ttl unknown');
ok(!w.step2TierKnown('degraded:backoff:no-data', null, 10),
  'step2 tier no-data unknown');

// Issue 8: update alertId unique per scope/event.
const uidA = w.step2UpdateAlertId(['thunder'], 2, 123456,
  'ev-primary', 'primary');
const uidB = w.step2UpdateAlertId(['thunder'], 2, 123456,
  'ev-route', 'route');
const uidC = w.step2UpdateAlertId(['thunder'], 2, 123456,
  'ev-dual', 'dual');
ok(uidA !== uidB && uidB !== uidC && uidA !== uidC,
  'step2 update alertId unique per scope/event');

// Issue 7: route departure+emergency bundle keeps the
// later expiry; mixed primary bundle keeps earliest.
const depExp = 1000000 + 30 * 60000;
const emergExp = 1000000 + 2 * 3600000;
const routeMeta = w.bundleMeta([
  { key: 'route_departure', sev: 2, text: 'x',
    expiresAt: depExp },
  { key: 'route_emergency', sev: 3, text: 'y',
    expiresAt: emergExp }], 1000000);
ok(routeMeta.expiresAt === emergExp,
  'step2 route bundle expiry is later route expiry');
const mixedMeta = w.bundleMeta([
  { key: 'route_departure', sev: 2, text: 'x',
    expiresAt: depExp },
  { key: 'route_emergency', sev: 3, text: 'y',
    expiresAt: emergExp },
  { key: 'thunder', sev: 3, text: 'z',
    expiresAt: 1000000 + 45 * 60000 }], 1000000);
ok(mixedMeta.expiresAt === depExp,
  'step2 mixed bundle expiry stays earliest');

// Issue 9: BMD Update invalid (area moved / expired)
// still carries references so the caller cancels.
const capXml = (expires, poly) =>
  '<alert><sender>cap@bmd.gov.bd</sender>' +
  '<status>Actual</status><scope>Public</scope>' +
  '<msgType>Update</msgType><identifier>ID2</identifier>' +
  '<references>cap@bmd.gov.bd,ID1,2026-12-30T00:00:00+06:00</references>' +
  '<info><language>en</language><event>Storm</event>' +
  '<severity>Severe</severity><headline>Storm warning</headline>' +
  '<expires>' + expires + '</expires>' +
  '<area><areaDesc>Far</areaDesc><polygon>' + poly +
  '</polygon></area></info></alert>';
const farPoly = '21.0,91.0 21.0,92.0 22.0,92.0 21.0,91.0';
const vArea = w.validateBmdCap(
  capXml('2999-01-01T00:00:00+06:00', farPoly),
  23.8, 90.4, Date.now(), null, null, []);
ok(!vArea.ok && vArea.why === 'area' &&
  vArea.msgType === 'Update' &&
  vArea.references[0] === 'ID1',
  'step2 bmd update area-moved carries references');
const vExp = w.validateBmdCap(
  capXml('2000-01-01T00:00:00+06:00', farPoly),
  23.8, 90.4, Date.now(), null, null, []);
ok(!vExp.ok && vExp.why === 'expired' &&
  vExp.references[0] === 'ID1',
  'step2 bmd update expired carries references');


// Server remainder: AQI age even on ok status, legacy
// baseline AQI ages out, fog vis evidence, TAF validity,
// active episode cap never drops a live episode early.
ok(!w.step2AqiKnown(120, 'ok', 20, 15),
  'step2 aqi ok-status stale age unknown');
ok(w.step2PrevAqi({ aqi: 250, at: 1000000 }, 1000000 + 44 * 60000) === 250,
  'step2 legacy prev aqi inside window');
ok(w.step2PrevAqi({ aqi: 250, at: 1000000 }, 1000000 + 46 * 60000) === -1,
  'step2 legacy prev aqi ages out');
ok(w.step2PrevAqi({ aqi: 250, aqiAt: 1000000, at: 1000000 + 40 * 60000 },
  1000000 + 46 * 60000) === -1,
  'step2 prev aqi original time kept');
const nowMs = 2000000000000;
ok(w.step2FogVisKnown('bmd', 5000, nowMs - 3600000, 'ok', 5, nowMs),
  'step2 fog vis bmd fresh known');
ok(!w.step2FogVisKnown('bmd', 5000, nowMs - 3 * 3600000, 'ok', 5, nowMs),
  'step2 fog vis bmd old obs unknown');
ok(!w.step2FogVisKnown('weatherapi', 5000, 0, 'ok', 20, nowMs),
  'step2 fog vis no obs old tier unknown');
ok(w.step2FogVisKnown('weatherapi', 5000, 0, 'ok', 5, nowMs),
  'step2 fog vis no obs fresh tier known');
ok(!w.step2FogVisKnown('google', -1, nowMs, 'ok', 5, nowMs),
  'step2 fog vis missing unknown');
const tafRaw = 'TAF VGHS 301800Z 3018/3124 00000KT 8000 NSC';
const tafNow = Date.UTC(2026, 11, 30, 19, 0);
ok(w.step2TafKnown(tafRaw, tafNow, 'ok', 0),
  'step2 taf valid known');
ok(w.step2TafKnown(tafRaw, tafNow, 'degraded:backoff:stale20m', 20),
  'step2 taf stale-served valid known');
ok(!w.step2TafKnown(tafRaw, tafNow, 'degraded:backoff:stale40m', 40),
  'step2 taf stale beyond window unknown');
ok(!w.step2TafKnown('TAF VGHS garbage', tafNow, 'ok', 0),
  'step2 taf unparseable unknown');
ok(!w.step2TafKnown(tafRaw, Date.UTC(2027, 0, 2), 'ok', 0),
  'step2 taf expired validity unknown');
const eps = Array.from({ length: 12 }, (_, i) => ({
  eventId: 'ev' + i, expiresAt: nowMs + 3600000 }));
ok(w.activeKeepEpisodes(eps, nowMs).length === 12,
  'step2 active episodes live kept past old cap');
ok(w.activeKeepEpisodes(
  [...eps, { eventId: 'old', expiresAt: nowMs - 1 }], nowMs)
  .length === 12, 'step2 active expired episode dropped');

// Blocker 3: BMD queue chronological (oldest pub first), so
// Alert+Cancel / Alert+Update in one poll process the Alert
// before the Cancel/Update that references it.
const bq = (guid, pub) => ({ guid, pub });
const cancelPair = [bq('cancel', 2000), bq('alert', 1000)];
ok(w.bmdQueueOrder(cancelPair).map(q => q.guid).join() ===
  'alert,cancel', 'blocker3 alert before cancel same poll');
const updatePair = [bq('update', 3000), bq('alert', 1000),
  bq('cancel', 4000)];
ok(w.bmdQueueOrder(updatePair).map(q => q.guid).join() ===
  'alert,update,cancel', 'blocker3 alert before update, cancel last');
ok(cancelPair[0].guid === 'cancel',
  'blocker3 queue order does not mutate input');
ok(w.bmdQueueOrder([bq('b', 1000), bq('a', 1000)])
  .map(q => q.guid).join() === 'b,a',
  'blocker3 equal pub keeps existing order (stable)');
ok(w.bmdQueueOrder([bq('new', 5000), bq('nopub', 0)])
  .map(q => q.guid).join() === 'nopub,new',
  'blocker3 missing pub treated oldest, never overtaken');

// Defer 1: sev1 cancel/update repush stages; sev1
// normal never repushes; sev2/sev3 stages unchanged.
ok(w.repushStage(1, 2 * 60000, 'cancel') === 1,
  'defer sev1 cancel repush stage1 at 2m');
ok(w.repushStage(1, 5 * 60000, 'update') === 2,
  'defer sev1 update repush stage2 at 5m');
ok(w.repushStage(1, 30 * 60000, '') === 0,
  'defer sev1 normal never repush');
ok(w.repushStage(1, 60000, 'cancel') === 0,
  'defer sev1 cancel not before 2m');
ok(w.repushStage(2, 2 * 60000, '') === 1 &&
  w.repushStage(3, 60000, '') === 1 &&
  w.repushStage(3, 10 * 60000, '') === 3,
  'defer sev2/sev3 repush stages unchanged (control)');

// Defer 5: orphan scope plan. Vanished route/dual/
// primary scopes become orphans, due only after grace;
// a scope still current under another role (dual became
// primary) is never an orphan; revived scope drops out.
const curA = { primary: 'kP', route: 'kR',
  dual: { home: 'kP', work: 'kW' } };
const planNew = w.step2OrphanPlan(null, curA, 1000000);
ok(planNew.orphans.length === 0 && planNew.changed,
  'defer orphan first index no orphans');
const curB = { primary: 'kP', route: null,
  dual: { home: 'kP' } };
const planGone = w.step2OrphanPlan(
  { cur: curA, orphans: [] }, curB, 2000000);
ok(planGone.orphans.map(o => o.k).sort().join() === 'kR,kW' &&
  planGone.due.length === 0,
  'defer orphan route+dual gone, grace not due');
const planDue = w.step2OrphanPlan(
  { cur: curB, orphans: planGone.orphans }, curB,
  2000000 + 10 * 60000);
ok(planDue.due.length === 2 && !planDue.changed,
  'defer orphan due after 10m grace');
const planRevive = w.step2OrphanPlan(
  { cur: curB, orphans: planGone.orphans }, curA,
  2000000 + 20 * 60000);
ok(planRevive.orphans.length === 0,
  'defer orphan revived scope cancels nothing');
const planSame = w.step2OrphanPlan(
  { cur: curA, orphans: [] }, curA, 3000000);
ok(planSame.orphans.length === 0 && !planSame.changed,
  'defer orphan unchanged scopes no write (control)');

// Defer 6: BMD dead CAP link drops; transient keeps retry.
ok(w.bmdCapDeadStatus(404) && w.bmdCapDeadStatus(410),
  'defer bmd cap 404/410 dead');
ok(!w.bmdCapDeadStatus(500) && !w.bmdCapDeadStatus(403) &&
  !w.bmdCapDeadStatus(200),
  'defer bmd cap transient not dead (control)');

// Defer 7: TAF month rollover Dec31 -> Jan1 validity,
// dense-fog group and clear evidence.
const tafNY = 'TAF VGHS 312300Z 3123/0106 00000KT 0400 FG ' +
  'BKN002';
const dec31 = Date.UTC(2026, 11, 31, 23, 30);
ok(w.tafValidToMs(tafNY, dec31) ===
  Date.UTC(2027, 0, 1, 6, 0),
  'defer taf validTo Dec31->Jan1');
ok(w.tafDenseFogSoon(tafNY, dec31, 23.8433, 90.3978),
  'defer taf dense fog across new year');
ok(w.step2TafKnown(tafNY, Date.UTC(2027, 0, 1, 0, 30),
  'ok', 0), 'defer taf known on Jan1 inside validity');
ok(!w.step2TafKnown(tafNY, Date.UTC(2027, 0, 1, 7, 0),
  'ok', 0), 'defer taf unknown after Jan1 expiry');
const tafFM = 'TAF VGHS 312300Z 3123/0106 00000KT 8000 NSC ' +
  'FM010100 0400 FG BKN002';
ok(w.tafDenseFogSoon(tafFM, dec31, 23.8433, 90.3978),
  'defer taf FM Jan1 fog group across new year');

console.log(fails ? 'STEP2_PURE_FAILED ' + fails : 'STEP2_PURE_OK');
process.exit(fails ? 1 : 0);
