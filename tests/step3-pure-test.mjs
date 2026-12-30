// Step 3 server pure helpers: copy polish + quiet info.
import * as w from '../server-push/worker/src/index.js';
let fails = 0;
const ok = (c, n) => { console.log((c ? 'PASS ' : 'FAIL ') + n); if (!c) fails++; };

// Copy polish: hazard lead-in dropped, detail kept.
ok(w.polishBody('Dense fog. Be careful on the road.') === '',
  'step3 fog body action-only');
ok(w.polishBody('Rain is coming suddenly. Chance of rain in the next 2 hours: 80%. Take an umbrella.')
  === 'Chance of rain in the next 2 hours: 80%.',
  'step3 rain coming detail kept');
ok(w.polishBody('Air is hazardous. AQI 320. Stay indoors if you can.')
  === 'AQI 320.', 'step3 aqi detail kept');
ok(w.polishBody('Thunderstorm may arrive within the next 2 hours.')
  === 'May arrive within the next 2 hours.',
  'step3 thunder timing kept');
ok(w.polishBody('Dense fog is forecast in the coming hours. Be careful on the road.')
  === 'Expected in the coming hours.', 'step3 fog forecast timing kept');
ok(w.polishBody('Rain has stopped. Sky now: Clear.\nMunshiganj - now 18°C, Clear')
  === 'Sky now: Clear.\nMunshiganj - now 18°C, Clear',
  'step3 bundle lines + place kept');
ok(w.polishBody('Dense fog.\nRain has stopped.')
  === 'Dense fog.\nRain has stopped.',
  'step3 bundle secondary hazard kept');
ok(w.polishBody('Dense fog.\nMunshiganj - now 18°C, Fog')
  === 'Munshiganj - now 18°C, Fog',
  'step3 single alert + place polished');
ok(w.polishBody('BMD warning text stays. Gusts 60 km/h.')
  === 'BMD warning text stays. Gusts 60 km/h.',
  'step3 unknown text untouched');
ok(w.polishBody('') === '' && w.polishBody(null) === '',
  'step3 empty body safe');
ok(w.bodyWithAction('Dense fog. Be careful on the road.',
    { hazard: 'fog_now' }, 2)
  === 'Visibility low. Drive slowly.',
  'step3 action first, no duplicate');

// Quiet decision: sev1 info only.
ok(w.quietInfoPure('rain_stopped', 1, '', 'rain_stop'),
  'step3 rain stopped quiet');
ok(w.quietInfoPure('temp_falling_forecast', 1, '', 'temp_swing'),
  'step3 temp forecast quiet');
ok(w.quietInfoPure('source_back', 1, '', ''),
  'step3 source back quiet');
ok(!w.quietInfoPure('rain_stopped', 2, '', 'rain_stop'),
  'step3 sev2 never quiet');
ok(!w.quietInfoPure('reminder', 1, '', 'calendar_reminder'),
  'step3 calendar never quiet');
ok(!w.quietInfoPure('holiday', 1, '', 'calendar_holiday'),
  'step3 holiday never quiet');
ok(!w.quietInfoPure('test', 1, '', 'test'),
  'step3 test never quiet');
ok(!w.quietInfoPure('source_problem', 1, '', ''),
  'step3 source problem never quiet');
ok(!w.quietInfoPure('rain_stopped', 1, 'update-silent', 'rain_stop'),
  'step3 step2 update untouched');
ok(!w.quietInfoPure('rain_stopped', 1, '', 'route_departure'),
  'step3 route never quiet');
ok(!w.quietInfoPure('', 1, '', ''),
  'step3 unknown old payload buzzes');
ok(!w.quietInfoPure(undefined, undefined, '', ''),
  'step3 missing fields buzz');

ok(w.actionLineHazard('bad_air', 3, '')
  === 'Stay indoors. Wear a mask outdoors.',
  'step3 aqi sev3 indoors action');
ok(w.bodyWithAction('Dense fog. Official text.',
    { hazard: 'bmd_warning' }, 2)
  .includes('Dense fog. Official text.'),
  'step3 bmd text not polished');

// Blocker: invalid sev is never quiet (exact sev===1).
for (const bad of [0, -1, null, '', false, undefined, '1', NaN])
  ok(!w.quietInfoPure('rain_stopped', bad, '', 'rain_stop'),
    'step3 invalid sev not quiet ' + String(bad));

// Blocker: BMD official guard via keys/eventId/nonNormal,
// even when derived hazard looks like quiet weather.
ok(!w.quietInfoPure('rain_stopped', 1, '', 'bmd_cap'),
  'step3 bmd_cap keys never quiet');
ok(!w.quietInfoPure('rain_stopped', 1, '', 'rain_stop,bmd_cap'),
  'step3 bmd in bundle keys never quiet');
ok(!w.quietInfoPure('rain_stopped', 1, '', 'rain_stop',
    'ev-bmd-abc123'),
  'step3 bmd eventId never quiet');
ok(!w.quietInfoPure('source_back', 1, '', 'source_ok',
    { canonicalId: 'bmd:warning:1' }),
  'step3 bmd canonicalId never quiet');
ok(!w.quietInfoPure('rain_stopped', 1, '', 'rain_stop',
    { nonNormal: true }),
  'step3 nonNormal never quiet');
ok(!w.quietInfoPure('rain_stopped', 1, '', 'rain_stop',
    { nonNormal: '1', scopeKind: 'bmd' }),
  'step3 nonNormal string never quiet');
ok(w.polishBody('Dense fog. Official BMD text.',
    { hazard: 'fog_now', keys: 'bmd_cap' })
  === 'Dense fog. Official BMD text.',
  'step3 polish bmd keys guard');
ok(w.polishBody('Dense fog. Be careful on the road.',
    'ev-bmd-abc123')
  === 'Dense fog. Be careful on the road.',
  'step3 polish bmd eventId guard');
ok(w.polishBody('Rain has stopped. Official text.',
    { nonNormal: true })
  === 'Rain has stopped. Official text.',
  'step3 polish nonNormal guard');
ok(w.bodyWithAction('Dense fog. Official BMD text.',
    { hazard: 'fog_now', keys: ['bmd_cap'],
      eventId: 'ev-bmd-abc123', nonNormal: true }, 2)
  .includes('Dense fog. Official BMD text.'),
  'step3 bodyWithAction derived bmd not polished');

// Blocker: calendar/control guard via keys and eventId.
for (const k of ['calendar_reminder', 'calendar', 'reminder',
    'calendar_holiday', 'holiday', 'test', 'pending_test',
    'route_departure', 'route'])
  ok(!w.quietInfoPure('rain_stopped', 1, '', k),
    'step3 guard keys never quiet ' + k);
ok(!w.quietInfoPure('rain_stopped', 1, '', 'rain_stop',
    'calendar:42:2027-01-01'),
  'step3 calendar eventId never quiet');
ok(!w.quietInfoPure('source_back', 1, '', 'source_ok',
    'control:server_ok:1'),
  'step3 control eventId never quiet');
ok(!w.quietInfoPure('source_back', 1, '', 'source_ok',
    { canonicalId: 'control:1', type: 'server_ok' }),
  'step3 control canonicalId never quiet');
ok(!w.quietInfoPure('rain_stopped', 1, '', 'rain_stop',
    { type: 'calendar_reminder', eventKey: 'holiday:2027-01-01' }),
  'step3 calendar type/eventKey never quiet');
ok(w.polishBody('Rain has stopped. Meeting at 5.',
    { keys: 'calendar_reminder' })
  === 'Rain has stopped. Meeting at 5.',
  'step3 polish calendar guard');

// Blocker: bundle secondary hazard name kept with detail;
// only primary/first line lead-in is cut.
ok(w.polishBody('Rain is coming suddenly. Chance of rain: 80%.\n' +
    'Dense fog. Visibility 50 m.')
  === 'Chance of rain: 80%.\nDense fog. Visibility 50 m.',
  'step3 bundle secondary detail kept');
ok(w.polishBody('Dense fog.\nRain has stopped. Sky now: Clear.')
  === 'Dense fog.\nRain has stopped. Sky now: Clear.',
  'step3 bundle whole primary + secondary detail kept');
ok(w.polishBody('Air is hazardous. AQI 320.\n' +
    'Rain has stopped. Sky now: Clear. Take an umbrella.')
  === 'AQI 320.\nRain has stopped. Sky now: Clear. Take an umbrella.',
  'step3 bundle secondary line unchanged');

// Fix 3: primary chosen by severity, not body order; only
// the primary line is polished, secondary unchanged.
ok(w.polishBody('Rain has stopped. Sky now: Clear.\n' +
    'Dense fog. Visibility 50 m.', { hazard: 'fog_now' })
  === 'Rain has stopped. Sky now: Clear.\nVisibility 50 m.',
  'step3 bundle primary not first, secondary unchanged');
ok(w.polishBody('Rain has stopped. Sky now: Clear.\nDense fog.',
    { hazard: 'fog_now' })
  === 'Rain has stopped. Sky now: Clear.\nDense fog.',
  'step3 bundle whole primary not first stays');
ok(w.polishBody('Munshiganj - now 18°C, Fog\n' +
    'Dense fog. Visibility 50 m.')
  === 'Munshiganj - now 18°C, Fog\nVisibility 50 m.',
  'step3 place line first, primary polished');
ok(w.polishBody('Munshiganj - now 18°C, Fog\n' +
    'Rain has stopped. Sky now: Clear.\n' +
    'Dense fog. Visibility 50 m.', { hazard: 'fog_now' })
  === 'Munshiganj - now 18°C, Fog\n' +
    'Rain has stopped. Sky now: Clear.\nVisibility 50 m.',
  'step3 place first + primary last, secondary unchanged');

// Fix 4: guard parity — bare string guard, cal/calh,
// prefixed ids, reminder_*/holiday_*/bmd_*/testing/a_test_b,
// control_*, server_ok/down, sim; polish keys guard too.
for (const s of ['reminder', 'holiday', 'calendar', 'bmd',
    'control'])
  ok(w.polishBody('Rain has stopped. Keep this text.', s)
    === 'Rain has stopped. Keep this text.',
    'step3 polish string guard ' + s);
for (const k of ['cal', 'calh', 'control_foo', 'server_ok',
    'server_down', 'sim', 'reminder_1', 'holiday_2027',
    'bmd_alert', 'a_test_b', 'testing'])
  ok(!w.quietInfoPure('rain_stopped', 1, '', k),
    'step3 guard keys never quiet ' + k);
for (const id of ['ev-calendar-1', 'push:bmd:1', 'cal:42',
    'calh:1'])
  ok(!w.quietInfoPure('rain_stopped', 1, '', 'rain_stop', id),
    'step3 guard prefixed id never quiet ' + id);
ok(w.polishBody('Rain has stopped. Eid holiday.',
    { keys: 'holiday_2027' })
  === 'Rain has stopped. Eid holiday.',
  'step3 polish holiday keys guard');
ok(w.polishBody('Rain has stopped. Server note.',
    { keys: 'control_foo' })
  === 'Rain has stopped. Server note.',
  'step3 polish control keys guard');
ok(w.polishBody('Dense fog. Official text.', 'push:bmd:1')
  === 'Dense fog. Official text.',
  'step3 polish prefixed bmd id guard');

// Fix 5: FCM sev exact parse — only exact 1 / "1" is sev1.
ok(w.sevExactPure(1) === 1 && w.sevExactPure('1') === 1,
  'step3 exact sev1 parses');
for (const bad of ['1abc', '1.9', undefined, null, '', false])
  ok(Number.isNaN(w.sevExactPure(bad)) &&
    !w.quietInfoPure('rain_stopped', w.sevExactPure(bad),
      '', 'rain_stop'),
    'step3 invalid fcm sev not quiet ' + String(bad));

// Fix 6: bad_air sev1 lead-only / empty body never empty.
ok(w.bodyWithAction('Air quality turned unhealthy.',
    { hazard: 'bad_air' }, 1)
  === 'Air quality turned unhealthy.',
  'step3 bad_air lead-only fallback');
ok(w.bodyWithAction('', { hazard: 'bad_air' }, 1) === 'Bad air',
  'step3 bad_air empty body fallback');

// Fix 7: missing space after thunderstorm lead; action
// case-insensitive (cancel/update never quiet).
ok(w.polishBody('Thunderstorm happening now.Stay safe.')
  === 'Stay safe.', 'step3 thunder lead missing space');
ok(w.polishBody('Thunderstorm may arrive within the next ' +
    '2 hours.Be ready.')
  === 'May arrive within the next 2 hours. Be ready.',
  'step3 thunder coming missing space');
ok(!w.quietInfoPure('rain_stopped', 1, 'CANCEL', 'rain_stop'),
  'step3 cancel action case never quiet');
ok(!w.quietInfoPure('rain_stopped', 1, 'Cancel-silent',
    'rain_stop'),
  'step3 cancel-silent case never quiet');
ok(!w.quietInfoPure('rain_stopped', 1, 'UPDATE', 'rain_stop'),
  'step3 update action case never quiet');
ok(!w.quietInfoPure('rain_stopped', 1, 'all_clear', 'rain_stop'),
  'step3 all_clear action never quiet');
ok(!w.quietInfoPure('rain_stopped', 1, ' ALL-CLEAR ', 'rain_stop'),
  'step3 all-clear action case never quiet');

// Fix 8: server-ok/server-down spellings, suffixed and
// prefixed server ids, and nonNormal "true" all guard.
for (const k of ['server-ok', 'server-down', 'server_ok-1',
    'foo_server_ok'])
  ok(!w.quietInfoPure('source_back', 1, '', k),
    'step3 server guard keys never quiet ' + k);
for (const k of ['server-ok', 'server-down'])
  ok(w.polishBody('Rain has stopped. Keep this text.',
      { keys: k }) === 'Rain has stopped. Keep this text.',
    'step3 polish server guard ' + k);
ok(!w.quietInfoPure('rain_stopped', 1, '', 'rain_stop',
    { nonNormal: 'true' }),
  'step3 nonNormal "true" never quiet');
ok(w.polishBody('Rain has stopped. Keep this text.',
    { nonNormal: 'true' })
  === 'Rain has stopped. Keep this text.',
  'step3 polish nonNormal "true" guard');

// Fix 9: bundle unknown hazard (lightning) has no lead,
// so no line is polished or advice-stripped; a single
// known-hazard line with no lead match still strips
// duplicate advice.
ok(w.polishBody('Rain has stopped. Sky now: Clear. ' +
    'Take an umbrella.\nLightning nearby. Stay indoors, ' +
    'away from open fields, trees and water.',
    { hazard: 'lightning' })
  === 'Rain has stopped. Sky now: Clear. ' +
    'Take an umbrella.\nLightning nearby. Stay indoors, ' +
    'away from open fields, trees and water.',
  'step3 lightning bundle lines intact');
ok(w.polishBody('Visibility 50 m. Be careful on the road.',
    { hazard: 'fog_now' }) === 'Visibility 50 m.',
  'step3 single known hazard non-matching strips advice');

// Fix 10: temp forecast lead exists (timing kept);
// decimal place line is not an alert line.
ok(w.polishBody('Temperature will suddenly drop in the ' +
    'next 3 hours. Now 24°C, later about 17°C.',
    { hazard: 'temp_falling_forecast' })
  === 'Expected in the next 3 hours. Now 24°C, ' +
    'later about 17°C.',
  'step3 temp_falling_forecast lead polished');
ok(w.polishBody('Rain has stopped. Sky now: Clear.\n' +
    'Temperature will suddenly drop in the next 3 hours. ' +
    'Now 24°C, later about 17°C.',
    { hazard: 'temp_falling_forecast' })
  === 'Rain has stopped. Sky now: Clear.\n' +
    'Expected in the next 3 hours. Now 24°C, ' +
    'later about 17°C.',
  'step3 temp forecast bundle primary polished');
ok(w.polishBody('Dense fog.\nMunshiganj - now 18.5°C, Fog')
  === 'Munshiganj - now 18.5°C, Fog',
  'step3 decimal place line kept, fog polished');

// Fix 11: empty body fallback for any hazard: original,
// then title, then titleForHazard (finalBodyPure parity).
ok(w.bodyWithAction('', { hazard: 'temp_rising' }, 1)
  === 'Temperature rising',
  'step3 empty body hazard title fallback');
ok(w.bodyWithAction('', { hazard: 'temp_rising',
    title: 'Munshiganj: Temperature rising' }, 1)
  === 'Munshiganj: Temperature rising',
  'step3 empty body title fallback');
ok(w.bodyWithAction('Temperature suddenly risen.',
    { hazard: 'temp_rising' }, 1)
  === 'Temperature suddenly risen.',
  'step3 lead-only body original fallback');
ok(w.bodyWithAction('', { hazard: 'unknown_hazard' }, 1)
  === 'Instaweather',
  'step3 empty body unknown hazard fallback');

console.log(fails ? 'STEP3_PURE_FAILED ' + fails : 'STEP3_PURE_OK');
process.exit(fails ? 1 : 0);
