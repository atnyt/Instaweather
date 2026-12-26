/**
 * Instaweather Apps Script watchdog (third layer, outside Cloudflare).
 *
 * What it does, and nothing else:
 *   - Every 5 minutes (installable time trigger) GET the main Worker
 *     health endpoint:
 *       https://instaweather-push.pallobhasan62.workers.dev/health
 *     Public answer shape (worker/src/index.js health()):
 *       {ok, down, heartbeatAgeSec, lastRunAgeSec} with
 *     ok = !down. down = both ages missing,
 *     heartbeatAgeSec > 90, or lastRunAgeSec > 720.
 *   - 2 consecutive failed checks = one down episode: ONE fixed-template
 *     FCM HTTP v1 control push pair (type=server_down) to the single
 *     device token in Script Properties, plus ONE fixed-template email
 *     to the hard-coded address below. While still down, an hourly
 *     silent reminder reuses the same controlId with a fresh ts (the app
 *     dedupes by controlId, so it renews its server-down flag without
 *     buzzing again; if the first push never arrived, the reminder is
 *     the one that buzzes).
 *   - 2 consecutive healthy checks after an episode = recovery:
 *     one type=server_ok push + one recovery email (one healthy
 *     blip during a flap never sends server_ok).
 *   - Every run pings healthchecks.io (URL from Script Properties) so a
 *     dead Apps Script / dead Google account is itself detected there.
 *     The ping means "this watchdog ran", NOT "the server is healthy":
 *     it is sent on down runs too. Use a SEPARATE healthchecks check
 *     for this watchdog; never reuse the main Worker's ping URL.
 *
 * Payload contract (verified against the app and both Workers):
 *   - The app has NO FCM topic subscription (PushReceiver.java); pushes
 *     go to the single device token only. Token rotation is manual:
 *     update the DEVICE_TOKEN Script Property (see README).
 *   - Each control event sends a PAIR (v3.88 screen-off sound
 *     test): (1) a system-displayed companion notification
 *     (title/body, channel_id "alerts", sound "default",
 *     visibility PUBLIC, tag = controlId, collapse_key
 *     "control-notify") so the phone can show/sound it even while
 *     the app container is frozen screen-off, and (2) the data-only
 *     control push with companion="1" so the app still runs its
 *     backup state machine + ack but does not render a duplicate.
 *     The hourly reminder is data-only (no companion, silent
 *     renew; app dedupes by controlId). Cloudflare watchdog stays
 *     data-only without companion; the app renders those itself.
 *   - data = {type, controlId, alertId (= controlId), title, body,
 *     ts (epoch ms, string), companion ("1" when paired)} — all
 *     values strings.
 *   - android = {priority: HIGH for server_down / NORMAL for
 *     server_ok, ttl: "900s", collapse_key: "control" (data) /
 *     "control-notify" (companion, so the pair cannot collapse
 *     into each other)}.
 *   - Title/body are the exact strings the Cloudflare watchdog uses.
 *   - The app acks control pushes to the two Cloudflare Workers only;
 *     Apps Script receives no ack, hence the fixed hourly reminder
 *     instead of ack-resend. v4.93: the app dedupes controls by a
 *     seen-id set + same-type suppression with refresh, so this
 *     watchdog's different controlId and hourly reminder no longer
 *     double-buzz against the Cloudflare watchdog.
 *   - v4.93 dead token: an UNREGISTERED result stops the pair
 *     (no second part sent) and parks push retries while the
 *     DEVICE_TOKEN property is unchanged (hash compared, token
 *     never logged/stored); updating DEVICE_TOKEN resumes at
 *     once with a fresh attempt budget. Email still sends.
 *     The park expires after 7 days (same as both Workers):
 *     one retry then happens, and a still-dead token re-parks
 *     with a fresh timestamp.
 *
 * Safety shape:
 *   - Fixed templates only. No function accepts a recipient, title,
 *     body, token or URL from a caller; there is no doGet/doPost web
 *     app, so nothing external can trigger a push or an email.
 *   - Keyless FCM auth: no service-account JSON/private key is
 *     downloaded or stored. ScriptApp.getOAuthToken() (the owner's
 *     authorized Apps Script token, manifest scope auth/iam) calls
 *     IAM Credentials generateAccessToken to impersonate the
 *     dedicated service account for a short-lived (10-minute) FCM
 *     token. Setup needs the Apps Script project linked to the GCP
 *     project, the IAM Service Account Credentials API enabled, and
 *     the owner granted Service Account Token Creator on that
 *     service account (see README).
 *   - Script Properties (Project Settings > Script properties):
 *     FCM_PROJECT_ID and FCM_CLIENT_EMAIL (not secret), plus
 *     DEVICE_TOKEN and HEALTHCHECK_PING_URL (secret — only there,
 *     never in this file, chat, or GitHub). Logs never print secret
 *     values or tokens — only present/missing and error categories.
 *   - Simulate functions are gated by Script Property
 *     SIMULATE_ENABLED=true and must be turned back to false after a
 *     test. They send the same fixed control template with a sim-
 *     controlId and a TEST body, and never touch episode state.
 *
 * Setup: see README.md in this folder. The final authorize clicks are
 * done by the account owner in his own Google account; no password or
 * key is ever typed into chat.
 */

// Central config (fixed values, documented): health URL
// and alert email are intentionally hard-coded so no
// caller/property can redirect pushes or mail. Change
// here only, then re-paste the whole file.
var CONFIG = {
  healthUrl:
    'https://instaweather-push.pallobhasan62.workers.dev/health',
  emailTo: 'asif.rana5c@gmail.com',
  timeZone: 'Asia/Dhaka'
};
var HEALTH_URL = CONFIG.healthUrl;
var EMAIL_TO = CONFIG.emailTo;
var TIME_ZONE = CONFIG.timeZone;

var FAILS_TO_ALERT = 2;
var HEALTHY_TO_RECOVER = 2;            // consecutive healthy checks
var CHECK_GAP_EXPIRY_MS = 20 * 60 * 1000; // unobserved gap: fail/
                                       // healthy streaks expire
var EPISODE_RENEW_MS = 7 * 24 * 60 * 60 * 1000; // reminder budget
                                       // renews weekly in a long episode
var REMINDER_MS = 60 * 60 * 1000;      // hourly silent reminder
var MAX_REMINDERS = 48;                // per episode (~2 days)
var MAX_PUSH_ATTEMPTS = 36;            // per transition, 5 min apart
var MAX_EMAIL_ATTEMPTS = 12;           // per transition
var MAX_EMAILS_PER_DAY = 20;           // flap guard, push unaffected
var CONTROL_TTL = '900s';
var RETRY_WINDOW_MS = 6 * 60 * 60 * 1000; // exhausted attempts reopen after 6h
var DEAD_TOKEN_TTL_MS = 7 * 24 * 60 * 60 * 1000; // dead-token park expiry

var DOWN_TITLE = 'Instaweather server problem';
var DOWN_BODY =
  'Weather server check stopped. Backup check started on your phone.';
var OK_TITLE = 'Instaweather server back';
var OK_BODY = 'Weather server is working again. Backup check off.';
var TEST_DOWN_BODY =
  'TEST only (Apps Script watchdog simulate). Backup check may ' +
  'start briefly on your phone; healthy server checks stop it.';
var TEST_OK_BODY =
  'TEST only (Apps Script watchdog simulate recovery).';

var PROP_NAMES = [
  'FCM_PROJECT_ID', 'FCM_CLIENT_EMAIL',
  'DEVICE_TOKEN', 'HEALTHCHECK_PING_URL'
];
var FCM_SCOPE = 'https://www.googleapis.com/auth/firebase.messaging';
var FCM_TOKEN_LIFETIME = '600s';  // short-lived impersonation token
var STATE_KEY = 'WATCHDOG_STATE_JSON';

// ------------------------------------------------------------------
// Entry points (run these from the editor; only checkWatchdog is
// called by the trigger)
// ------------------------------------------------------------------

/** Trigger entry point. Also safe to run manually (= checkNow). */
function checkWatchdog() {
  var lock = LockService.getScriptLock();
  if (!lock.tryLock(30000)) {
    Logger.log('watchdog: another run is active, skipping');
    return;
  }
  try {
    runCheck_();
  } finally {
    lock.releaseLock();
  }
}

/** Manual one-off check, same code path as the trigger. */
function checkNow() {
  checkWatchdog();
  showStatus();
}

/**
 * One-time setup: validate properties, (re)create exactly one
 * 5-minute trigger for checkWatchdog. Running this first is also the
 * authorize step: Google asks for the manifest scopes here.
 */
function setupWatchdog() {
  var missing = missingProps_();
  if (missing.length) {
    Logger.log('setup: MISSING Script Properties: ' +
      missing.join(', ') +
      ' — add them in Project Settings > Script properties, ' +
      'then run setupWatchdog again. Trigger NOT created.');
    return;
  }
  var removed = removeTriggers_();
  ScriptApp.newTrigger('checkWatchdog')
    .timeBased().everyMinutes(5).create();
  Logger.log('setup: OK. Removed ' + removed +
    ' old checkWatchdog trigger(s), created one every-5-minutes ' +
    'trigger. Next: run validateFcmAuth, then checkNow.');
}

/** Delete the trigger (watchdog stops; state/properties stay). */
function removeWatchdogTrigger() {
  Logger.log('removed ' + removeTriggers_() +
    ' checkWatchdog trigger(s). Watchdog is now OFF.');
}

/** Log state + config presence. Never logs secret values. */
function showStatus() {
  var props = PropertiesService.getScriptProperties();
  var lines = ['--- Instaweather Apps Script watchdog status ---'];
  PROP_NAMES.forEach(function (name) {
    var v = props.getProperty(name);
    lines.push(name + ': ' + (v ? 'set' : 'MISSING'));
  });
  lines.push('SIMULATE_ENABLED: ' +
    (props.getProperty('SIMULATE_ENABLED') === 'true'
      ? 'true (turn back to false after testing)' : 'false'));
  var triggers = ScriptApp.getProjectTriggers().filter(function (t) {
    return t.getHandlerFunction() === 'checkWatchdog';
  });
  lines.push('checkWatchdog triggers: ' + triggers.length +
    (triggers.length === 1 ? ' (correct)' :
      ' (expected exactly 1 — run setupWatchdog)'));
  try {
    lines.push('MailApp remaining daily quota: ' +
      MailApp.getRemainingDailyQuota());
  } catch (e) {
    lines.push('MailApp quota: unavailable (' + errName_(e) + ')');
  }
  lines.push('state: ' + JSON.stringify(loadState_()));
  Logger.log(lines.join('\n'));
}

/**
 * Check property formats without sending anything and without logging
 * values. Keyless impersonation itself is proven by validateFcmAuth.
 */
function validateConfig() {
  var props = PropertiesService.getScriptProperties();
  var problems = [];
  var projectId = props.getProperty('FCM_PROJECT_ID') || '';
  if (!/^[a-z0-9][a-z0-9-]{4,}$/.test(projectId)) {
    problems.push('FCM_PROJECT_ID missing or malformed');
  }
  var clientEmail = props.getProperty('FCM_CLIENT_EMAIL') || '';
  if (clientEmail.indexOf('@') < 0 ||
      clientEmail.indexOf('.iam.gserviceaccount.com') < 0) {
    problems.push('FCM_CLIENT_EMAIL missing or not a service-account ' +
      'email (...@....iam.gserviceaccount.com)');
  }
  var token = props.getProperty('DEVICE_TOKEN') || '';
  if (token.length < 50) {
    problems.push('DEVICE_TOKEN missing or too short (copy it from ' +
      'the app: Safe > SERVER > Server push token > Copy token)');
  }
  var ping = props.getProperty('HEALTHCHECK_PING_URL') || '';
  if (ping.indexOf('https://hc-ping.com/') !== 0) {
    problems.push('HEALTHCHECK_PING_URL missing or not an ' +
      'https://hc-ping.com/... URL (separate check for this ' +
      'watchdog, not the main Worker one)');
  }
  Logger.log(problems.length
    ? 'validateConfig: PROBLEMS:\n- ' + problems.join('\n- ')
    : 'validateConfig: all properties present and well-formed ' +
      '(values not shown).');
}

/**
 * Prove keyless impersonation can mint an FCM access token. Sends NO
 * push. Logs only success/failure category, never the token.
 */
function validateFcmAuth() {
  var r = getFcmAccessToken_();
  Logger.log(r.ok
    ? 'validateFcmAuth: OK — keyless impersonation accepted by ' +
      'Google (no push sent).'
    : 'validateFcmAuth: FAILED — ' + r.error +
      '. Check: Apps Script linked to the GCP project, IAM Service ' +
      'Account Credentials API enabled, owner has Service Account ' +
      'Token Creator on FCM_CLIENT_EMAIL, and that service account ' +
      'has the Firebase Cloud Messaging API Admin role in the same ' +
      'project as FCM_PROJECT_ID.');
}

/**
 * Pure-logic self-test: health decision + payload shape. No network,
 * no push, no email, no state change.
 */
function selfTest() {
  var fails = [];
  function expect(name, cond) {
    if (!cond) fails.push(name);
  }
  expect('healthy fresh ages',
    decideHealth_(200, {ok: true, down: false,
      heartbeatAgeSec: 10, lastRunAgeSec: 60}).healthy);
  expect('heartbeat stale = down',
    !decideHealth_(200, {ok: true, down: true,
      heartbeatAgeSec: 200, lastRunAgeSec: 60}).healthy);
  expect('run stale = down',
    !decideHealth_(200, {ok: true, down: true,
      heartbeatAgeSec: 10, lastRunAgeSec: 900}).healthy);
  expect('both ages missing = down',
    !decideHealth_(200, {ok: true, down: true,
      heartbeatAgeSec: null, lastRunAgeSec: null}).healthy);
  expect('heartbeat missing but run fresh = healthy (mirrors Worker)',
    decideHealth_(200, {ok: true, down: false,
      heartbeatAgeSec: null, lastRunAgeSec: 60}).healthy);
  expect('negative heartbeat age = down (future timestamp)',
    !decideHealth_(200, {ok: true, down: false,
      heartbeatAgeSec: -3600, lastRunAgeSec: 60}).healthy);
  expect('negative run age = down (future timestamp)',
    !decideHealth_(200, {ok: true, down: false,
      heartbeatAgeSec: 10, lastRunAgeSec: -3600}).healthy);
  expect('small clock skew still healthy',
    decideHealth_(200, {ok: true, down: false,
      heartbeatAgeSec: -5, lastRunAgeSec: 60}).healthy);
  expect('ok false + down true = fail (ok is !down)',
    !decideHealth_(200, {ok: false, down: true,
      heartbeatAgeSec: 200, lastRunAgeSec: 60}).healthy);
  expect('controlId valid shapes',
    validControlId_('server_down', 'down-abc-123') &&
    validControlId_('server_ok', 'ok-abc-123') &&
    validControlId_('server_down', 'sim-abc-123'));
  expect('controlId invalid shapes rejected',
    !validControlId_('server_down', null) &&
    !validControlId_('server_down', '') &&
    !validControlId_('server_down', 'ok-abc-123') &&
    !validControlId_('server_ok', 'down-abc-123') &&
    !validControlId_('server_down', 'down-bad id!') &&
    !validControlId_('bogus', 'down-abc-123'));
  expect('state sanitize: invalid controlIds nulled',
    sanitizeState_({controlId: 'junk',
      recoveryControlId: 42}).controlId === null &&
    sanitizeState_({controlId: 'junk',
      recoveryControlId: 42}).recoveryControlId === null);
  expect('http 500 = fail',
    !decideHealth_(500, null).healthy);
  expect('bad json = fail',
    !decideHealth_(200, null).healthy);

  var down = buildControlMessage_('server_down', 'down-test', 123,
    'TOKEN', DOWN_TITLE, DOWN_BODY).message;
  expect('down: token target only, no topic/condition',
    !!down.token && !down.topic && !down.condition);
  expect('down data: data-only, companion flag set',
    !down.notification &&
    !(down.android && down.android.notification) &&
    down.data.companion === '1');
  var note = buildNotificationMessage_('server_down', 'down-test',
    'TOKEN', DOWN_TITLE, DOWN_BODY).message;
  expect('down companion: notification title/body, no data',
    note.notification.title === DOWN_TITLE &&
    note.notification.body === DOWN_BODY && !note.data);
  expect('down companion: alerts channel/default sound/public/tag',
    note.android.notification.channel_id === 'alerts' &&
    note.android.notification.sound === 'default' &&
    note.android.notification.visibility === 'PUBLIC' &&
    note.android.notification.tag === 'down-test');
  expect('down companion: HIGH/900s/control-notify',
    note.android.priority === 'HIGH' &&
    note.android.ttl === '900s' &&
    note.android.collapse_key === 'control-notify');
  expect('down: data contract',
    down.data.type === 'server_down' &&
    down.data.controlId === 'down-test' &&
    down.data.alertId === 'down-test' &&
    down.data.title === DOWN_TITLE &&
    down.data.body === DOWN_BODY &&
    down.data.ts === '123');
  expect('down: android HIGH/900s/control',
    down.android.priority === 'HIGH' &&
    down.android.ttl === '900s' &&
    down.android.collapse_key === 'control');
  var ok = buildControlMessage_('server_ok', 'ok-test', 456,
    'TOKEN', OK_TITLE, OK_BODY).message;
  expect('ok: android NORMAL/900s/control',
    ok.android.priority === 'NORMAL' &&
    ok.android.ttl === '900s' &&
    ok.android.collapse_key === 'control');
  var okNote = buildNotificationMessage_('server_ok', 'ok-test',
    'TOKEN', OK_TITLE, OK_BODY).message;
  expect('ok companion: NORMAL/control-notify',
    okNote.android.priority === 'NORMAL' &&
    okNote.android.collapse_key === 'control-notify');

  expect('retry window: exhausted + 6h reopens',
    retryWindowReopen_(36, 36, 1000, 1000 + RETRY_WINDOW_MS));
  expect('retry window: exhausted recently stays closed',
    !retryWindowReopen_(36, 36, 1000, 1000 + 60000));
  expect('retry window: attempts left stays closed',
    !retryWindowReopen_(3, 36, 1000, 1000 + RETRY_WINDOW_MS));

  expect('state sanitize: array state resets to object',
    sanitizeState_([]).consecutiveFails === 0);
  expect('state sanitize: primitive state resets to object',
    sanitizeState_(5).alertedDown === false);
  var legacy = sanitizeState_({alertedDown: true});
  expect('state sanitize: legacy counters default, no NaN',
    legacy.downPushAttempts === 0 && legacy.reminderCount === 0 &&
    legacy.recoveryPushAttempts === 0);
  expect('state sanitize: valid values preserved',
    sanitizeState_({consecutiveFails: 2}).consecutiveFails === 2);

  expect('dead token parse: UNREGISTERED',
    fcmDeadToken_('{"error":{"status":"UNREGISTERED"}}'));
  expect('dead token parse: payload INVALID_ARGUMENT not dead',
    !fcmDeadToken_('{"error":{"status":"INVALID_ARGUMENT",' +
      '"message":"bad collapse key"}}'));
  expect('dead token parse: substring in message not dead',
    !fcmDeadToken_('{"error":{"status":"INVALID_ARGUMENT",' +
      '"message":"UNREGISTERED collapse key"}}'));
  expect('state sanitize: pair part flags defaulted',
    sanitizeState_({}).downCompanionOk === false &&
    sanitizeState_({downDataOk: true}).downDataOk === true);
  expect('dead token hash: stable, token-sensitive',
    tokenHash_('abc') === tokenHash_('abc') &&
    tokenHash_('abc') !== tokenHash_('abd'));
  expect('state sanitize: deadTokenHash string kept/defaulted',
    sanitizeState_({deadTokenHash: 'x-y'}).deadTokenHash === 'x-y' &&
    sanitizeState_({deadTokenHash: 42}).deadTokenHash === '');
  expect('dead token park: fresh marker parks',
    deadTokenParkActive_(1000000, 1000000 + 3600000));
  expect('dead token park: expires after 7 days',
    !deadTokenParkActive_(1000000,
      1000000 + DEAD_TOKEN_TTL_MS));
  expect('dead token park: missing/future marker expires',
    !deadTokenParkActive_(0, 1000000) &&
    !deadTokenParkActive_(2000000, 1000000));
  expect('state sanitize: deadTokenAt kept/defaulted',
    sanitizeState_({deadTokenAt: 123}).deadTokenAt === 123 &&
    sanitizeState_({deadTokenAt: 'x'}).deadTokenAt === 0);

  Logger.log(fails.length
    ? 'selfTest: FAIL — ' + fails.join('; ')
    : 'selfTest: PASS (health decision + payload shape; ' +
      'nothing was sent).');
}

// ------------------------------------------------------------------
// Simulate (manual test only, gated, fixed template, no state change)
// ------------------------------------------------------------------

function simulateDownTest() {
  if (!simulateEnabled_()) return;
  var controlId = 'sim-' + Utilities.getUuid();
  var push = sendControlPush_('server_down', controlId, Date.now(),
    DOWN_TITLE, TEST_DOWN_BODY);
  var mail = sendWatchdogEmail_('test-down',
    'simulateDownTest run manually in the Apps Script editor.',
    push);
  Logger.log('simulateDownTest: push ' +
    (push.ok ? 'accepted by FCM' : 'FAILED (' + push.error + ')') +
    ', email ' + (mail.ok ? 'sent' : 'FAILED (' + mail.error + ')') +
    '. Phone should show the TEST notification and backup check may ' +
    'start briefly. Now run simulateRecoveryTest, then set ' +
    'SIMULATE_ENABLED back to false.');
}

function simulateRecoveryTest() {
  if (!simulateEnabled_()) return;
  var controlId = 'sim-' + Utilities.getUuid();
  var push = sendControlPush_('server_ok', controlId, Date.now(),
    OK_TITLE, TEST_OK_BODY);
  var mail = sendWatchdogEmail_('test-ok',
    'simulateRecoveryTest run manually in the Apps Script editor.',
    push);
  Logger.log('simulateRecoveryTest: push ' +
    (push.ok ? 'accepted by FCM' : 'FAILED (' + push.error + ')') +
    ', email ' + (mail.ok ? 'sent' : 'FAILED (' + mail.error + ')') +
    '. Set SIMULATE_ENABLED back to false now.');
}

/** Fixed-template test email only (no push). */
function sendTestEmail() {
  if (!simulateEnabled_()) return;
  var mail = sendWatchdogEmail_('test-email',
    'sendTestEmail run manually in the Apps Script editor.', null);
  Logger.log('sendTestEmail: ' +
    (mail.ok ? 'sent to ' + EMAIL_TO
             : 'FAILED (' + mail.error + ')'));
}

function simulateEnabled_() {
  var on = PropertiesService.getScriptProperties()
    .getProperty('SIMULATE_ENABLED') === 'true';
  if (!on) {
    Logger.log('simulate: blocked. Set Script Property ' +
      'SIMULATE_ENABLED=true first, run the test, then set it ' +
      'back to false.');
  }
  return on;
}

// ------------------------------------------------------------------
// Core check / episode state machine
// ------------------------------------------------------------------

function runCheck_() {
  var state = loadState_();
  var now = Date.now();
  var health = fetchHealth_();
  // Streak expiry across an unobserved gap (trigger paused /
  // script dead): fails or healthy checks from before the gap
  // must not combine with today's sample into a false episode
  // or a false recovery.
  if (!state.lastCheckAt ||
      now - state.lastCheckAt > CHECK_GAP_EXPIRY_MS ||
      state.lastCheckAt > now + CHECK_GAP_EXPIRY_MS) {
    if (!state.alertedDown) {
      state.consecutiveFails = 0;
      state.firstFailAt = null;
    }
    state.consecutiveHealthy = 0;
  }
  // Episode expiry/renewal: a corrupt/future episode start is
  // repaired, and after 7 days the hourly-reminder budget
  // renews so a very long episode is never permanently silent
  // (same controlId, no new buzz episode).
  if (state.alertedDown) {
    if (!state.episodeStartedAt ||
        state.episodeStartedAt > now + CHECK_GAP_EXPIRY_MS) {
      state.episodeStartedAt = now;
    } else if (now - state.episodeStartedAt >= EPISODE_RENEW_MS) {
      state.episodeStartedAt = now;
      state.reminderAttempts = 0;
      state.reminderCount = 0;
      state.lastReminderAttemptAt = 0;
    }
  }
  // Corrupt/missing controlIds are repaired with a fresh id
  // (and fresh attempt counters) instead of burning every
  // attempt on FCM-invalid pushes with a null/garbage id.
  if (state.alertedDown &&
      !validControlId_('server_down', state.controlId)) {
    state.controlId = 'down-' + Utilities.getUuid();
    state.downPushOk = false;
    state.downCompanionOk = false;
    state.downDataOk = false;
    state.downPushAttempts = 0;
    state.downPushLastAttemptAt = 0;
    state.reminderCount = 0;
    state.reminderAttempts = 0;
    state.lastReminderAttemptAt = 0;
  }
  if (state.pendingRecovery &&
      !validControlId_('server_ok', state.recoveryControlId)) {
    state.recoveryControlId = 'ok-' + Utilities.getUuid();
    state.recoveryPushOk = false;
    state.recoveryCompanionOk = false;
    state.recoveryDataOk = false;
    state.recoveryPushAttempts = 0;
    state.recoveryPushLastAttemptAt = 0;
  }
  state.lastCheckAt = now;
  state.lastHealthOk = health.healthy;
  state.lastReason = health.reason;
  state.lastHeartbeatAgeSec = health.heartbeatAgeSec;
  state.lastRunAgeSec = health.lastRunAgeSec;

  if (health.healthy) {
    state.consecutiveFails = 0;
    state.firstFailAt = null;
    state.consecutiveHealthy = (state.consecutiveHealthy || 0) + 1;
    if (state.alertedDown && !state.pendingRecovery &&
        state.consecutiveHealthy >= HEALTHY_TO_RECOVER) {
      state.pendingRecovery = true;
      state.recoveredAt = now;
      state.recoveryControlId = 'ok-' + Utilities.getUuid();
      state.recoveryPushOk = false;
      state.recoveryCompanionOk = false;
      state.recoveryDataOk = false;
      state.recoveryEmailOk = false;
      state.recoveryPushAttempts = 0;
      state.recoveryEmailAttempts = 0;
      state.recoveryPushLastAttemptAt = 0;
      state.recoveryEmailLastAttemptAt = 0;
    }
    if (state.pendingRecovery) {
      // Persist episode/controlId BEFORE sending: a crash
      // after FCM accepts must not re-alert with a new id.
      saveState_(state);
      attemptRecovery_(state, now);
      saveState_(state);
    }
  } else {
    state.consecutiveHealthy = 0;
    if (state.pendingRecovery && state.recoveryPushOk) {
      // Phone was told "server back", then it failed again: that
      // episode is over. Require a fresh 2 consecutive fails before
      // the next down alert.
      resetEpisode_(state);
      state.consecutiveFails = 1;
      state.firstFailAt = now;
    } else {
      // Still the same episode (recovery notice never reached the
      // phone): cancel the pending recovery, keep alerting state.
      state.pendingRecovery = false;
      state.consecutiveFails = (state.consecutiveFails || 0) + 1;
      if (!state.firstFailAt) state.firstFailAt = now;
    }
    state.lastFailReason = health.reason;
    if (!state.alertedDown &&
        state.consecutiveFails >= FAILS_TO_ALERT) {
      state.alertedDown = true;
      state.controlId = 'down-' + Utilities.getUuid();
      state.episodeStartedAt = now;
      state.downPushOk = false;
      state.downCompanionOk = false;
      state.downDataOk = false;
      state.downEmailOk = false;
      state.downPushAttempts = 0;
      state.downEmailAttempts = 0;
      state.reminderCount = 0;
      state.reminderAttempts = 0;
      state.lastReminderAttemptAt = 0;
      state.downPushLastAttemptAt = 0;
      state.downEmailLastAttemptAt = 0;
      state.lastPushAt = 0;
      state.lastPushError = '';
    }
    if (state.alertedDown) {
      saveState_(state);
      attemptDownAlert_(state, now, health);
      saveState_(state);
    }
  }

  // Dead-man ping every run, down or healthy: it proves THIS
  // watchdog ran. Sent last so a crash above is caught by
  // healthchecks as silence.
  var ping = pingHealthchecks_();
  state.lastHealthcheckPingAt = now;
  state.lastHealthcheckPingOk = ping.ok;
  if (!ping.ok) state.lastHealthcheckPingError = ping.error;
  saveState_(state);
  Logger.log('watchdog run: health=' +
    (health.healthy ? 'healthy' : 'FAIL (' + health.reason + ')') +
    ' consecutiveFails=' + state.consecutiveFails +
    ' alertedDown=' + state.alertedDown +
    ' healthcheckPing=' + (ping.ok ? 'ok' : ping.error));
}

/**
 * Pure: an exhausted attempt counter reopens after
 * RETRY_WINDOW_MS, so a long episode is never permanently
 * silenced by early failures (v4.19).
 */
function retryWindowReopen_(attempts, max, lastAttemptAt, now) {
  return attempts >= max && !!lastAttemptAt &&
    now - lastAttemptAt >= RETRY_WINDOW_MS;
}

/**
 * Pure: is a dead-token park still active? Missing or
 * future timestamps are corrupt/legacy markers and expire
 * at once (one retry re-marks with a sane time); a valid
 * marker parks for DEAD_TOKEN_TTL_MS (7 days, same as
 * both Workers), then one retry happens.
 */
function deadTokenParkActive_(deadTokenAt, now) {
  return typeof deadTokenAt === 'number' &&
    isFinite(deadTokenAt) && deadTokenAt > 0 &&
    deadTokenAt <= now &&
    now - deadTokenAt < DEAD_TOKEN_TTL_MS;
}

/**
 * v4.93 dead-token gate: true while the DEVICE_TOKEN
 * property is still the known-dead token (push retries
 * park, email unaffected). A changed token clears the
 * marker and resets push attempt budgets so recovery is
 * immediate, not after the 6h retry window. The park
 * also expires after 7 days: the marker clears, budgets
 * reset, and one retry happens (a still-dead token
 * re-parks with a fresh deadTokenAt).
 */
function deadTokenParked_(state) {
  if (!state.deadTokenHash) return false;
  var token = PropertiesService.getScriptProperties()
    .getProperty('DEVICE_TOKEN') || '';
  // Empty token property must not clear the park (it
  // reset attempt budgets every run); park until a token
  // is set again or the 7-day expiry passes.
  if (!token) return deadTokenParkActive_(
    state.deadTokenAt, Date.now());
  if (tokenHash_(token) === state.deadTokenHash &&
      deadTokenParkActive_(state.deadTokenAt, Date.now()))
    return true;
  state.deadTokenHash = '';
  state.deadTokenAt = 0;
  state.downPushAttempts = 0;
  state.recoveryPushAttempts = 0;
  state.reminderAttempts = 0;
  return false;
}

function attemptDownAlert_(state, now, health) {
  // Exhausted counters with no last-attempt time (corrupt /
  // legacy state) reopen immediately: retryWindowReopen_ needs
  // a timestamp and would otherwise silence the episode forever.
  if (!state.downPushOk &&
      state.downPushAttempts >= MAX_PUSH_ATTEMPTS &&
      !state.downPushLastAttemptAt) state.downPushAttempts = 0;
  if (!state.downEmailOk &&
      state.downEmailAttempts >= MAX_EMAIL_ATTEMPTS &&
      !state.downEmailLastAttemptAt) state.downEmailAttempts = 0;
  // Attempt exhaustion must not permanently silence the
  // episode: after 6h the counters reopen for a fresh window.
  if (!state.downPushOk && retryWindowReopen_(
        state.downPushAttempts, MAX_PUSH_ATTEMPTS,
        state.downPushLastAttemptAt, now)) {
    state.downPushAttempts = 0;
  }
  if (!state.downEmailOk && retryWindowReopen_(
        state.downEmailAttempts, MAX_EMAIL_ATTEMPTS,
        state.downEmailLastAttemptAt, now)) {
    state.downEmailAttempts = 0;
  }
  var pushResult = null;
  if (!state.downPushOk && deadTokenParked_(state)) {
    pushResult = {ok: false, deadToken: true,
      error: 'UNREGISTERED parked (7-day expiry): update ' +
        'DEVICE_TOKEN Script Property from the app'};
    state.lastPushError = pushResult.error;
  } else if (!state.downPushOk &&
      state.downPushAttempts < MAX_PUSH_ATTEMPTS) {
    state.downPushAttempts++;
    state.downPushLastAttemptAt = now;
    // Pair partial failure: retry only the failed part
    // (a delivered companion must not re-buzz on every
    // data-part retry, up to 36 attempts).
    pushResult = sendControlPush_('server_down', state.controlId,
      now, DOWN_TITLE, DOWN_BODY, true,
      {companion: !!state.downCompanionOk,
       data: !!state.downDataOk});
    if (pushResult.companionOk) state.downCompanionOk = true;
    if (pushResult.dataOk) state.downDataOk = true;
    if (pushResult.ok) {
      state.downPushOk = true;
      state.lastPushAt = now;
      state.lastPushError = '';
    } else {
      state.lastPushError = pushResult.error;
      if (pushResult.deadToken) {
        state.deadTokenHash = pushResult.tokenHash || '';
        state.deadTokenAt = now;
      }
    }
  } else if (state.downPushOk && !deadTokenParked_(state) &&
      now - Math.max(state.lastPushAt || 0,
        state.lastReminderAttemptAt || 0) >= REMINDER_MS &&
      (state.reminderAttempts || 0) < MAX_REMINDERS) {
    // Same controlId, fresh ts: app renews its server-down flag,
    // dedupe by controlId means no second buzz if it got the first.
    // v4.19: record the ATTEMPT (success or failure) so a failing
    // reminder throttles to hourly and counts toward the cap,
    // instead of retrying every 5 minutes forever.
    state.lastReminderAttemptAt = now;
    state.reminderAttempts = (state.reminderAttempts || 0) + 1;
    var reminder = sendControlPush_('server_down', state.controlId,
      now, DOWN_TITLE, DOWN_BODY, false);
    if (reminder.ok) {
      state.lastPushAt = now;
      state.reminderCount++;
      state.lastPushError = '';
    } else {
      state.lastPushError = reminder.error;
      if (reminder.deadToken) {
        state.deadTokenHash = reminder.tokenHash || '';
        state.deadTokenAt = now;
      }
    }
  }
  if (!state.downEmailOk &&
      state.downEmailAttempts < MAX_EMAIL_ATTEMPTS) {
    state.downEmailAttempts++;
    state.downEmailLastAttemptAt = now;
    var mail = sendWatchdogEmail_('down',
      'Health check failed ' + state.consecutiveFails +
      ' time(s) in a row. Reason: ' + health.reason +
      '. heartbeatAgeSec=' + health.heartbeatAgeSec +
      ', lastRunAgeSec=' + health.lastRunAgeSec + '.',
      pushResult || (state.downPushOk
        ? {ok: true}
        : {ok: false, error: state.lastPushError || 'not sent yet'}),
      state);
    if (mail.ok) state.downEmailOk = true;
    // v4.19: daily-cap rejection is not an attempt; the email
    // retries next day with its attempt budget intact.
    else if (mail.capRejected) state.downEmailAttempts--;
  }
}

function attemptRecovery_(state, now) {
  // Same exhausted-without-timestamp repair as the down path:
  // the recovery notice must always be retryable.
  if (!state.recoveryPushOk &&
      state.recoveryPushAttempts >= MAX_PUSH_ATTEMPTS &&
      !state.recoveryPushLastAttemptAt)
    state.recoveryPushAttempts = 0;
  if (!state.recoveryEmailOk &&
      state.recoveryEmailAttempts >= MAX_EMAIL_ATTEMPTS &&
      !state.recoveryEmailLastAttemptAt)
    state.recoveryEmailAttempts = 0;
  if (!state.recoveryPushOk && retryWindowReopen_(
        state.recoveryPushAttempts, MAX_PUSH_ATTEMPTS,
        state.recoveryPushLastAttemptAt, now)) {
    state.recoveryPushAttempts = 0;
  }
  if (!state.recoveryEmailOk && retryWindowReopen_(
        state.recoveryEmailAttempts, MAX_EMAIL_ATTEMPTS,
        state.recoveryEmailLastAttemptAt, now)) {
    state.recoveryEmailAttempts = 0;
  }
  var pushResult = null;
  if (!state.recoveryPushOk && deadTokenParked_(state)) {
    pushResult = {ok: false, deadToken: true,
      error: 'UNREGISTERED parked (7-day expiry): update ' +
        'DEVICE_TOKEN Script Property from the app'};
    state.lastPushError = pushResult.error;
  } else if (!state.recoveryPushOk &&
      state.recoveryPushAttempts < MAX_PUSH_ATTEMPTS) {
    state.recoveryPushAttempts++;
    state.recoveryPushLastAttemptAt = now;
    pushResult = sendControlPush_('server_ok',
      state.recoveryControlId, now, OK_TITLE, OK_BODY, true,
      {companion: !!state.recoveryCompanionOk,
       data: !!state.recoveryDataOk});
    if (pushResult.companionOk)
      state.recoveryCompanionOk = true;
    if (pushResult.dataOk) state.recoveryDataOk = true;
    if (pushResult.ok) state.recoveryPushOk = true;
    else {
      state.lastPushError = pushResult.error;
      if (pushResult.deadToken) {
        state.deadTokenHash = pushResult.tokenHash || '';
        state.deadTokenAt = now;
      }
    }
  }
  if (!state.recoveryEmailOk &&
      state.recoveryEmailAttempts < MAX_EMAIL_ATTEMPTS) {
    state.recoveryEmailAttempts++;
    state.recoveryEmailLastAttemptAt = now;
    var mail = sendWatchdogEmail_('ok',
      'Health check is healthy again. Down episode started ' +
      fmtTime_(state.episodeStartedAt) + ', recovered ' +
      fmtTime_(state.recoveredAt) + '.',
      pushResult || (state.recoveryPushOk
        ? {ok: true}
        : {ok: false, error: state.lastPushError || 'not sent yet'}),
      state);
    if (mail.ok) state.recoveryEmailOk = true;
    else if (mail.capRejected) state.recoveryEmailAttempts--;
  }
  // v4.19: the episode ends only once the phone was actually
  // told server_ok (email exhaustion alone may end it; push
  // exhaustion may not — the retry window above reopens it,
  // so recovery is never permanently silenced).
  var emailDone = state.recoveryEmailOk ||
    state.recoveryEmailAttempts >= MAX_EMAIL_ATTEMPTS;
  if (state.recoveryPushOk && emailDone) {
    resetEpisode_(state);
  }
}

function resetEpisode_(state) {
  // deadTokenHash/deadTokenAt intentionally survive episode
  // reset: the token stays dead until DEVICE_TOKEN changes
  // or the 7-day park expires.
  state.consecutiveHealthy = 0;
  state.alertedDown = false;
  state.pendingRecovery = false;
  state.controlId = null;
  state.episodeStartedAt = null;
  state.downPushOk = false;
  state.downCompanionOk = false;
  state.downDataOk = false;
  state.downEmailOk = false;
  state.downPushAttempts = 0;
  state.downEmailAttempts = 0;
  state.reminderCount = 0;
  state.reminderAttempts = 0;
  state.lastReminderAttemptAt = 0;
  state.downPushLastAttemptAt = 0;
  state.downEmailLastAttemptAt = 0;
  state.recoveryControlId = null;
  state.recoveryPushOk = false;
  state.recoveryCompanionOk = false;
  state.recoveryDataOk = false;
  state.recoveryEmailOk = false;
  state.recoveryPushAttempts = 0;
  state.recoveryEmailAttempts = 0;
  state.recoveryPushLastAttemptAt = 0;
  state.recoveryEmailLastAttemptAt = 0;
  state.recoveredAt = null;
}

// ------------------------------------------------------------------
// Health fetch + decision (mirrors Worker health() / app ServerWatch)
// ------------------------------------------------------------------

function fetchHealth_() {
  var status = 0;
  var body = null;
  try {
    var res = UrlFetchApp.fetch(
      HEALTH_URL + '?watchdog=apps-script&t=' + Date.now(), {
        method: 'get',
        muteHttpExceptions: true,
        followRedirects: false,
        headers: {'Accept': 'application/json',
                  'Cache-Control': 'no-cache'}
      });
    status = res.getResponseCode();
    if (status === 200) {
      try { body = JSON.parse(res.getContentText()); }
      catch (e) { body = null; }
    }
  } catch (e) {
    return {healthy: false, reason: 'fetch_error_' + errName_(e),
            heartbeatAgeSec: null, lastRunAgeSec: null};
  }
  return decideHealth_(status, body);
}

/** Pure decision, unit-tested by selfTest(). */
function decideHealth_(status, body) {
  var hb = body && typeof body.heartbeatAgeSec === 'number' &&
      isFinite(body.heartbeatAgeSec) ? body.heartbeatAgeSec : null;
  var run = body && typeof body.lastRunAgeSec === 'number' &&
      isFinite(body.lastRunAgeSec) ? body.lastRunAgeSec : null;
  function fail(reason) {
    return {healthy: false, reason: reason,
            heartbeatAgeSec: hb, lastRunAgeSec: run};
  }
  if (status !== 200) return fail('http_' + status);
  if (!body || typeof body !== 'object') return fail('bad_json');
  // Worker health ok is !down: ok:false with down:true is a
  // truthful down answer, not a malformed one.
  if (body.ok !== true && body.down !== true)
    return fail('ok_not_true');
  if (hb === null && run === null) return fail('no_ages');
  // Negative age = future timestamp on the Worker (corruption):
  // it must never read as fresh. Small skew (<=60s) is tolerated.
  if (hb !== null && hb < -60) return fail('heartbeat_future_' + hb + 's');
  if (run !== null && run < -60) return fail('run_future_' + run + 's');
  if (hb !== null && hb > 90) return fail('heartbeat_stale_' + hb + 's');
  if (run !== null && run > 720) return fail('run_stale_' + run + 's');
  if (body.down === true) return fail('down_flag');
  return {healthy: true, reason: 'healthy',
          heartbeatAgeSec: hb, lastRunAgeSec: run};
}

// ------------------------------------------------------------------
// FCM HTTP v1 (keyless impersonation -> short token -> messages:send)
// ------------------------------------------------------------------

/** Pure payload builder, shape-tested by selfTest(). */
function buildControlMessage_(type, controlId, tsMs, token,
                              title, body, companion) {
  var data = {
    type: type,
    controlId: controlId,
    alertId: controlId,
    title: title,
    body: body,
    ts: String(tsMs)
  };
  // companion=1: a system notification twin was sent for this
  // controlId; the app runs state/ack but must not render again.
  if (companion !== false) data.companion = '1';
  return {
    message: {
      token: token,
      data: data,
      android: {
        priority: type === 'server_down' ? 'HIGH' : 'NORMAL',
        ttl: CONTROL_TTL,
        collapse_key: 'control'
      }
      // No notification payload in THIS message: data-only control,
      // exactly like the Cloudflare watchdog.
    }
  };
}

/**
 * Companion system notification (v3.88): displayed/sounded by the
 * phone system itself, so it can reach the user screen-off even if
 * the app container is frozen and the data twin is delayed. No
 * data payload, so it can never trigger app logic twice; tapping
 * it just opens the app. Channel "alerts" is the app's existing
 * high-importance channel (manifest default_notification_channel).
 */
function buildNotificationMessage_(type, controlId, token,
                                   title, body) {
  return {
    message: {
      token: token,
      notification: {title: title, body: body},
      android: {
        priority: type === 'server_down' ? 'HIGH' : 'NORMAL',
        ttl: CONTROL_TTL,
        collapse_key: 'control-notify',
        notification: {
          channel_id: 'alerts',
          sound: 'default',
          visibility: 'PUBLIC',
          tag: controlId,
          notification_priority: type === 'server_down'
            ? 'PRIORITY_HIGH' : 'PRIORITY_DEFAULT',
          default_vibrate_timings: true
        }
      }
    }
  };
}

/**
 * Send the control event. Default: companion notification first
 * (system shows/sounds it), then the data twin (app state/ack).
 * companion=false (hourly reminder) sends data only. ok only when
 * every sent part was accepted by FCM, so a partial failure is
 * retried by the episode logic (same controlId/tag dedupes).
 */
/** Pure: controlId must match its transition type. */
function validControlId_(type, controlId) {
  if (typeof controlId !== 'string' || controlId.length > 128) {
    return false;
  }
  if (type === 'server_down') {
    return /^(down|sim)-[A-Za-z0-9-]{1,120}$/.test(controlId);
  }
  if (type === 'server_ok') {
    return /^(ok|sim)-[A-Za-z0-9-]{1,120}$/.test(controlId);
  }
  return false;
}

function sendControlPush_(type, controlId, tsMs, title, body,
                          companion, skip) {
  if (!validControlId_(type, controlId) ||
      typeof tsMs !== 'number' || !isFinite(tsMs) || tsMs <= 0 ||
      typeof title !== 'string' || !title ||
      typeof body !== 'string' || !body) {
    return {ok: false, error: 'invalid control push arguments'};
  }
  var props = PropertiesService.getScriptProperties();
  var projectId = props.getProperty('FCM_PROJECT_ID');
  var token = props.getProperty('DEVICE_TOKEN');
  if (!projectId || !token) {
    return {ok: false, error: 'missing FCM_PROJECT_ID or DEVICE_TOKEN'};
  }
  var auth = getFcmAccessToken_();
  if (!auth.ok) return {ok: false, error: 'oauth: ' + auth.error};
  var parts = [];
  if (companion !== false && !(skip && skip.companion)) {
    parts.push(['notification', buildNotificationMessage_(
      type, controlId, token, title, body)]);
  }
  if (!(skip && skip.data)) {
    parts.push(['data', buildControlMessage_(
      type, controlId, tsMs, token, title, body, companion)]);
  }
  var errors = [];
  var deadToken = false;
  var partOk = {companion: !!(skip && skip.companion),
    data: !!(skip && skip.data)};
  for (var i = 0; i < parts.length; i++) {
    try {
      var res = UrlFetchApp.fetch(
        'https://fcm.googleapis.com/v1/projects/' +
          encodeURIComponent(projectId) + '/messages:send', {
          method: 'post',
          contentType: 'application/json',
          headers: {Authorization: 'Bearer ' + auth.accessToken},
          payload: JSON.stringify(parts[i][1]),
          muteHttpExceptions: true
        });
      var code = res.getResponseCode();
      if (code === 200) {
        if (parts[i][0] === 'notification') partOk.companion = true;
        else partOk.data = true;
      } else {
        var text = res.getContentText();
        errors.push(parts[i][0] + '_http_' + code + ' ' +
          fcmErrorCategory_(text));
        // v4.93: dead token - do not send the second part
        // to the same dead token.
        if (fcmDeadToken_(text)) { deadToken = true; break; }
      }
    } catch (e) {
      errors.push(parts[i][0] + '_fetch_' + errName_(e));
    }
  }
  return errors.length
    ? {ok: false, error: 'fcm_' + errors.join('; '),
       deadToken: deadToken, companionOk: partOk.companion,
       dataOk: partOk.data,
       tokenHash: deadToken ? tokenHash_(token) : ''}
    : {ok: true, companionOk: partOk.companion,
       dataOk: partOk.data};
}

function getFcmAccessToken_() {
  var clientEmail = PropertiesService.getScriptProperties()
    .getProperty('FCM_CLIENT_EMAIL');
  if (!clientEmail) {
    return {ok: false, error: 'missing FCM_CLIENT_EMAIL'};
  }
  // Cache the short-lived impersonation token in script
  // cache (never properties/logs), keyed by service
  // account, so retries do not mint a token every run.
  var cacheKey = 'fcm-access-' + tokenHash_(clientEmail);
  try {
    var cached = CacheService.getScriptCache().get(cacheKey);
    if (cached) return {ok: true, accessToken: cached};
  } catch (e) {}
  var userToken;
  try {
    userToken = ScriptApp.getOAuthToken();
  } catch (e) {
    return {ok: false, error: 'script_oauth_' + errName_(e) +
      ' (re-authorize: run setupWatchdog and Allow)'};
  }
  if (!userToken) {
    return {ok: false, error: 'script_oauth_empty ' +
      '(re-authorize: run setupWatchdog and Allow)'};
  }
  try {
    var res = UrlFetchApp.fetch(
      'https://iamcredentials.googleapis.com/v1/projects/-/' +
        'serviceAccounts/' + encodeURIComponent(clientEmail) +
        ':generateAccessToken', {
        method: 'post',
        contentType: 'application/json',
        headers: {Authorization: 'Bearer ' + userToken},
        payload: JSON.stringify({
          scope: [FCM_SCOPE],
          lifetime: FCM_TOKEN_LIFETIME
        }),
        muteHttpExceptions: true
      });
    var code = res.getResponseCode();
    var data = null;
    try { data = JSON.parse(res.getContentText()); } catch (e) {}
    if (code === 200 && data && data.accessToken) {
      try {
        var ttl = 540;
        if (data.expireTime) {
          var expMs = Date.parse(data.expireTime);
          if (isFinite(expMs)) {
            ttl = Math.max(60, Math.min(540,
              Math.floor((expMs - Date.now()) / 1000) - 60));
          }
        }
        CacheService.getScriptCache()
          .put(cacheKey, data.accessToken, ttl);
      } catch (e) {}
      return {ok: true, accessToken: data.accessToken};
    }
    var status = data && data.error && data.error.status
      ? String(data.error.status).slice(0, 40) : '';
    return {ok: false, error: 'iamcredentials_http_' + code +
      (status ? ' ' + status : '')};
  } catch (e) {
    return {ok: false, error: 'iamcredentials_fetch_' + errName_(e)};
  }
}

/**
 * Pure v4.93: FCM dead-token result. UNREGISTERED always
 * (SENDER_ID_MISMATCH is a sender/project config error,
 * not a dead token — never park on it); INVALID_ARGUMENT
 * only when
 * FCM names the registration token (payload bugs must
 * never park a live token).
 */
function fcmDeadToken_(text) {
  // Parse the FCM error JSON (substring matching parked
  // live tokens when UNREGISTERED appeared anywhere in a
  // message); fall back to exact status tokens only.
  var t = String(text || '');
  try {
    var d = JSON.parse(t);
    var err = d && d.error;
    if (!err) return false;
    var codes = [err.status];
    if (err.details && err.details.length) {
      for (var i = 0; i < err.details.length; i++) {
        if (err.details[i]) codes.push(err.details[i].errorCode);
      }
    }
    if (codes.indexOf('UNREGISTERED') >= 0) return true;
    var msg = String(err.message || '');
    return codes.indexOf('INVALID_ARGUMENT') >= 0 &&
      /registration token/i.test(msg) &&
      /(not a valid|invalid|unregistered)/i.test(msg);
  } catch (e) {
    return t === 'UNREGISTERED' ||
      t === 'registration-token-not-registered';
  }
}

/** Pure: identity hash of a token (never the token). */
function tokenHash_(token) {
  var t = String(token || '');
  var h1 = 0x811c9dc5, h2 = 0x01000193;
  for (var i = 0; i < t.length; i++) {
    var c = t.charCodeAt(i);
    h1 = Math.imul(h1 ^ c, 0x01000193) >>> 0;
    h2 = Math.imul(h2 ^ (c + 0x9e37), 0x85ebca6b) >>> 0;
  }
  return h1.toString(16) + '-' + h2.toString(16) + '-' + t.length;
}

function fcmErrorCategory_(text) {
  var t = String(text || '');
  if (fcmDeadToken_(t)) {
    return 'UNREGISTERED (device token dead — update DEVICE_TOKEN ' +
      'Script Property from the app)';
  }
  if (t.indexOf('PERMISSION_DENIED') >= 0) {
    return 'PERMISSION_DENIED (service-account role/project?)';
  }
  if (t.indexOf('INVALID_ARGUMENT') >= 0) return 'INVALID_ARGUMENT';
  if (t.indexOf('QUOTA_EXCEEDED') >= 0) return 'QUOTA_EXCEEDED';
  if (t.indexOf('UNAVAILABLE') >= 0) return 'UNAVAILABLE';
  return 'see FCM error in Executions log category only';
}



// ------------------------------------------------------------------
// Email (fixed recipient, fixed templates) + healthchecks ping
// ------------------------------------------------------------------

function sendWatchdogEmail_(kind, detail, pushResult, state) {
  // Flap guard for real episodes (test emails are manual, exempt).
  if (state && (kind === 'down' || kind === 'ok')) {
    var today = Utilities.formatDate(new Date(), TIME_ZONE,
      'yyyy-MM-dd');
    if (state.emailDay !== today) {
      state.emailDay = today;
      state.emailsToday = 0;
    }
    if ((state.emailsToday || 0) >= MAX_EMAILS_PER_DAY) {
      return {ok: false, capRejected: true,
        error: 'daily watchdog email cap (' +
        MAX_EMAILS_PER_DAY + ') reached; push still sent'};
    }
  }
  var subjects = {
    'down': '[Instaweather] Server DOWN — Apps Script watchdog',
    'ok': '[Instaweather] Server back — Apps Script watchdog',
    'test-down': '[Instaweather] TEST server-down — Apps Script watchdog',
    'test-ok': '[Instaweather] TEST recovery — Apps Script watchdog',
    'test-email': '[Instaweather] TEST email — Apps Script watchdog'
  };
  var pushLine = pushResult
    ? (pushResult.ok
        ? 'Phone push: accepted by FCM.'
        : 'Phone push: FAILED (' + pushResult.error + '). ' +
          'Open the app — it checks the server itself and starts ' +
          'backup check.')
    : 'Phone push: not part of this test.';
  var body = [
    'Instaweather Apps Script watchdog (outside Cloudflare).',
    '',
    detail,
    pushLine,
    'Time: ' + fmtTime_(Date.now()) + ' (Asia/Dhaka)',
    'Health URL: ' + HEALTH_URL,
    '',
    'Fixed-template automatic email. No reply needed. ' +
    'কোনো password/token কাউকে পাঠাবে না — এই email কখনো তা চাইবে না।'
  ].join('\n');
  try {
    MailApp.sendEmail({
      to: EMAIL_TO,
      subject: subjects[kind] || subjects['down'],
      body: body,
      name: 'Instaweather Watchdog'
    });
    if (state && (kind === 'down' || kind === 'ok')) {
      state.emailsToday = (state.emailsToday || 0) + 1;
    }
    return {ok: true};
  } catch (e) {
    return {ok: false, error: 'mail_' + errName_(e)};
  }
}

function pingHealthchecks_() {
  var url = PropertiesService.getScriptProperties()
    .getProperty('HEALTHCHECK_PING_URL');
  if (!url || url.indexOf('https://hc-ping.com/') !== 0) {
    return {ok: false, error: 'HEALTHCHECK_PING_URL not set'};
  }
  try {
    var res = UrlFetchApp.fetch(url.replace(/\/+$/, ''), {
      method: 'get',
      muteHttpExceptions: true
    });
    var code = res.getResponseCode();
    return code >= 200 && code < 300
      ? {ok: true}
      : {ok: false, error: 'healthcheck_http_' + code};
  } catch (e) {
    return {ok: false, error: 'healthcheck_fetch_' + errName_(e)};
  }
}

// ------------------------------------------------------------------
// State + small helpers
// ------------------------------------------------------------------

function loadState_() {
  var raw = PropertiesService.getScriptProperties()
    .getProperty(STATE_KEY);
  var state = {};
  if (raw) {
    try { state = JSON.parse(raw) || {}; } catch (e) { state = {}; }
  }
  return sanitizeState_(state);
}

/** Pure state repair, unit-tested by selfTest(). */
function sanitizeState_(state) {
  // Corrupt/legacy state must self-repair, never wedge the
  // watchdog: a JSON array/primitive would drop every named
  // field on save (streaks reset each run, down never alerts),
  // and a missing counter becomes NaN on ++, after which every
  // "< MAX" attempt check is false and the episode goes
  // permanently silent. Default every numeric/boolean field
  // the state machine increments or compares.
  if (!state || typeof state !== 'object' ||
      Object.prototype.toString.call(state) === '[object Array]') {
    state = {};
  }
  var numFields = [
    'consecutiveFails', 'consecutiveHealthy',
    'downPushAttempts', 'downEmailAttempts',
    'recoveryPushAttempts', 'recoveryEmailAttempts',
    'reminderCount', 'reminderAttempts', 'emailsToday',
    'lastCheckAt', 'lastPushAt', 'lastReminderAttemptAt',
    'downPushLastAttemptAt', 'downEmailLastAttemptAt',
    'recoveryPushLastAttemptAt', 'recoveryEmailLastAttemptAt',
    'episodeStartedAt', 'firstFailAt', 'recoveredAt', 'deadTokenAt'
  ];
  numFields.forEach(function (name) {
    if (typeof state[name] !== 'number' || !isFinite(state[name]) ||
        state[name] < 0) {
      state[name] = 0;
    }
  });
  var boolFields = [
    'alertedDown', 'pendingRecovery',
    'downPushOk', 'downEmailOk', 'recoveryPushOk', 'recoveryEmailOk',
    'downCompanionOk', 'downDataOk',
    'recoveryCompanionOk', 'recoveryDataOk'
  ];
  boolFields.forEach(function (name) {
    if (typeof state[name] !== 'boolean') state[name] = false;
  });
  if (!validControlId_('server_down', state.controlId)) {
    state.controlId = null;
  }
  if (!validControlId_('server_ok', state.recoveryControlId)) {
    state.recoveryControlId = null;
  }
  ['emailDay', 'lastReason', 'lastFailReason', 'lastPushError',
   'lastHealthcheckPingError', 'deadTokenHash'].forEach(function (name) {
    if (typeof state[name] !== 'string') state[name] = '';
  });
  return state;
}

function saveState_(state) {
  PropertiesService.getScriptProperties()
    .setProperty(STATE_KEY, JSON.stringify(state));
}

function missingProps_() {
  var props = PropertiesService.getScriptProperties();
  return PROP_NAMES.filter(function (name) {
    return !props.getProperty(name);
  });
}

function removeTriggers_() {
  var removed = 0;
  ScriptApp.getProjectTriggers().forEach(function (t) {
    if (t.getHandlerFunction() === 'checkWatchdog') {
      ScriptApp.deleteTrigger(t);
      removed++;
    }
  });
  return removed;
}

function fmtTime_(ms) {
  if (!ms) return 'unknown';
  return Utilities.formatDate(new Date(ms), TIME_ZONE,
    'yyyy-MM-dd HH:mm:ss');
}

function errName_(e) {
  return e && e.name ? String(e.name).slice(0, 40) : 'error';
}
