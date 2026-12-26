// v4.93 phase3 pure regression: dead-token parse/hash and
// token selection must agree between main + watchdog workers.
import * as w from '../server-push/worker/src/index.js';
import * as wd from '../server-push/watchdog/src/index.js';
let fails = 0;
const ok = (c, n) => { console.log((c ? 'PASS ' : 'FAIL ') + n); if (!c) fails++; };
const dead = '{"error":{"code":404,"status":"UNREGISTERED","details":[{"errorCode":"UNREGISTERED"}]}}';
const payload = '{"error":{"status":"INVALID_ARGUMENT","message":"bad collapse key"}}';
const tokInv = '{"error":{"status":"INVALID_ARGUMENT","message":"The registration token is not a valid FCM registration token"}}';
for (const [n, m] of [['worker', w], ['watchdog', wd]]) {
  ok(m.fcmDeadTokenPure(404, dead) === true, n + ' UNREGISTERED dead');
  ok(m.fcmDeadTokenPure(400, payload) === false, n + ' payload INVALID_ARGUMENT not dead');
  ok(m.fcmDeadTokenPure(400, tokInv) === true, n + ' token INVALID_ARGUMENT dead');
  ok(m.fcmDeadTokenPure(200, dead) === false, n + ' 200 not dead');
  ok(m.tokenHashPure('abc') === m.tokenHashPure('abc'), n + ' hash stable');
  ok(m.tokenHashPure('abc') !== m.tokenHashPure('abd'), n + ' hash sensitive');
  const sync = { token: null, tokenDeadHash: m.tokenHashPure('dead'), tokenDeadAt: Date.now() };
  ok(m.syncToken({ DEVICE_TOKEN: 'dead' }, sync) === null, n + ' dead fallback blocked');
  ok(m.syncToken({ DEVICE_TOKEN: 'alive' }, sync) === 'alive', n + ' alive fallback');
  ok(m.syncToken({ DEVICE_TOKEN: 'dead' }, { token: 'live' }) === 'live', n + ' sync token wins');
}
ok(w.tokenHashPure('same-token') === wd.tokenHashPure('same-token'),
  'hash identical worker/watchdog');
console.log(fails ? 'PHASE3_PURE_FAILED ' + fails : 'PHASE3_PURE_OK');
process.exit(fails ? 1 : 0);
