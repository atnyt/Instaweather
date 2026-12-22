# Instaweather Apps Script Watchdog

তৃতীয় স্তরের পাহারা, Cloudflare-এর বাইরে: Google Apps Script প্রতি ৫ মিনিটে
main Worker-এর health দেখে। পরপর ২ বার fail হলে phone-এ `server_down` push
আর email পাঠায়, server ফিরলে recovery push + email। Cloudflare পুরো বন্ধ
হলেও এই পথ Cloudflare-এর ওপর নির্ভর করে না।

Third-layer watchdog outside Cloudflare: a Google Apps Script time trigger
checks the main Worker's health every 5 minutes. Two consecutive failures
send one fixed-template FCM `server_down` push to the phone plus one email;
recovery sends `server_ok` plus a recovery email. Every run pings
healthchecks.io so a dead script/account is itself detected.

**সবচেয়ে জরুরি নিয়ম / Most important rule:** কোনো password, private key,
device token বা ping URL chat-এ, GitHub-এ বা এই ফাইলে কখনো বসাবে না।
সব secret শুধু Script Properties-এ, তুমি নিজে তোমার Google account-এ বসাবে।
Never paste any password/key/token into chat or GitHub — secrets go only
into Script Properties, entered by you in your own Google account.

---

## কীভাবে কাজ করে / How it works

- Health endpoint (Worker code থেকে যাচাই করা):
  `GET https://instaweather-push.pallobhasan62.workers.dev/health`
  উত্তর: `{ok, down, heartbeatAgeSec, lastRunAgeSec}`।
  Down ধরা হয় যদি: HTTP 200 না হয়, উত্তর পড়া না যায়, `ok` true না হয়,
  দুই age-ই missing, `heartbeatAgeSec > 90`, বা `lastRunAgeSec > 720`।
  (Heartbeat missing কিন্তু weather run fresh হলে healthy — Worker আর
  app-এর নিয়মের সঙ্গে মিলিয়ে।)
- ১ বার fail = শুধু গোনা হয়, alert নয়। পরপর ২ বার fail = একটা episode:
  একটা `server_down` push + একটা email। Push/email fail হলে পরের run-গুলোতে
  আবার চেষ্টা হয় (push সর্বোচ্চ ৩৬ বার, email ১২ বার, প্রতি ৫ মিনিটে)।
- Down থাকা অবস্থায় প্রতি ৬০ মিনিটে একটা silent reminder push যায় — একই
  `controlId`, নতুন `ts`। App `controlId` দিয়ে dedupe করে, তাই প্রথমটা
  পেয়ে থাকলে আবার বাজবে না, শুধু server-down flag renew হবে; প্রথমটা না
  পৌঁছালে reminder-টাই বাজবে। সর্বোচ্চ ৪৮টা reminder (প্রায় ২ দিন)।
- প্রথম healthy check-এ recovery: একটা `server_ok` push + একটা email।
- প্রতি run-এ healthchecks.io ping যায় — down run-এও। Ping মানে
  "watchdog নিজে চলেছে", "server healthy" নয়। তাই এর জন্য **আলাদা**
  healthchecks check লাগবে; main Worker-এর ping URL এখানে বসালে দুটো
  একে অপরকে ঢেকে ফেলবে।
- কোনো web app (`doGet`/`doPost`) নেই, বাইরে থেকে কেউ push/email
  trigger করতে পারে না। Recipient, title, body, health URL — সব code-এ
  fixed template; arbitrary push পাঠানোর কোনো পথ নেই।

### FCM payload (app যা আশা করে, code পড়ে যাচাই করা)

App-এ কোনো FCM **topic** subscription নেই (`PushReceiver.java`) — push
যায় শুধু একটা **device token**-এ। Control push **data-only**: কোনো
`notification` payload নেই, app নিজে title/body দেখায়।

```json
{
  "message": {
    "token": "<DEVICE_TOKEN from Script Properties>",
    "data": {
      "type": "server_down",
      "controlId": "down-<uuid>",
      "alertId": "down-<uuid>",
      "title": "Instaweather server problem",
      "body": "Weather server check stopped. Always-on started on your phone.",
      "ts": "<epoch ms as string>"
    },
    "android": {
      "priority": "HIGH",
      "ttl": "900s",
      "collapse_key": "control"
    }
  }
}
```

Recovery-তে `type: "server_ok"`, `controlId: "ok-<uuid>"`,
title `Instaweather server back`,
body `Weather server is working again. Always-on off.`,
priority `NORMAL`। Title/body Cloudflare watchdog-এর সঙ্গে হুবহু এক।
App ack পাঠায় শুধু দুই Cloudflare Worker-কে, Apps Script ack পায় না —
তাই ack-resend-এর বদলে fixed hourly reminder।

---

## Setup — তুমি নিজে click করবে / Setup clicks (owner only)

Account: **pallobhasan62@gmail.com**। অন্য account-এ login থাকলে আগে
switch করো। কেউ পাঠানো project authorize করবে না — শুধু নিজে বানানো
project-ই authorize করবে।

### 1. Apps Script project বানাও

1. Browser-এ `script.google.com` খোলো, pallobhasan62@gmail.com দিয়ে
   login আছে কিনা দেখো।
2. **New project** click করো।
3. উপরে project নামে click করে নাম দাও: `Instaweather Apps Script Watchdog`
4. `Code.gs` ফাইলের ভেতরের সব মুছে এই folder-এর `Code.gs`-এর পুরো
   লেখা paste করো। **Save** (Ctrl+S / disk icon)।
5. বামে gear icon **Project Settings** → **Show "appsscript.json"
   manifest file in editor** tick দাও।
6. Editor-এ ফিরে `appsscript.json` খোলো, ভেতরের সব মুছে এই folder-এর
   `appsscript.json` paste করো। Save। এতে timezone `Asia/Dhaka` আর
   মাত্র ৩টা permission scope আছে:
   - `script.external_request` — health/FCM/healthchecks HTTP call
   - `script.send_mail` — alert email পাঠানো
   - `script.scriptapp` — ৫ মিনিটের trigger বানানো/মোছা

### 2. Dedicated FCM service account বানাও (scoped)

Broad Firebase Admin account reuse না করে শুধু এই watchdog-এর জন্য
আলাদা service account, একটাই role:

1. `console.cloud.google.com` খোলো, উপরে app-এর Firebase project-টাই
   select আছে কিনা নিশ্চিত হও (ভুল project হলে push যাবে না)।
2. **IAM & Admin → Service Accounts → Create service account**।
3. Name: `instaweather-apps-script-watchdog` → **Create and continue**।
4. Role-এ শুধু **Firebase Cloud Messaging API Admin**
   (`roles/firebasecloudmessaging.admin`) দাও। Editor/Owner বা অন্য
   কোনো role দেবে না। → **Continue → Done**।
5. তালিকায় নতুন service account-এ click → **Keys → Add key →
   Create new key → JSON → Create**। একটা JSON file download হবে।
6. ওই JSON থেকে ৩টা value লাগবে: `project_id`, `client_email`,
   `private_key`। Script Properties-এ বসানোর পর download করা JSON
   file-টা delete করে দাও বা নিজের নিরাপদ জায়গায় রাখো — chat/GitHub-এ
   কখনো নয়। Key ফাঁস হলে একই Keys page থেকে key delete করে নতুন বানাবে।

### 3. Device token নাও (phone থেকে)

App-এ: **Safe → SERVER → Server push token → Copy token**।
Token chat-এ পাঠাবে না; সরাসরি Script Properties-এ paste করবে।
সাবধান: **Register again** চাপলে token বদলে যেতে পারে — বদলালে
`DEVICE_TOKEN` property-ও নিজে update করতে হবে। Watchdog Cloudflare
বন্ধ অবস্থায় নতুন token নিজে আনতে পারে না (token sync হয় Cloudflare-এই),
এটা এই পথের আসল limit। Log/email-এ `UNREGISTERED` দেখলে বুঝবে token
মরে গেছে, নতুনটা বসাতে হবে।

### 4. healthchecks.io-তে আলাদা check বানাও

1. `healthchecks.io`-তে login → **Add Check**।
2. Name: `Instaweather Apps Script watchdog alive`
3. Period: **5 minutes**, Grace: **10 minutes**।
   (Trigger-এর সময় একটু এদিক-ওদিক হয়, grace কম হলে false alarm আসবে।
   Script/account মরে গেলে প্রায় ১০–১৫ মিনিটে email আসবে।)
4. Ping URL copy করো (`https://hc-ping.com/...` আকারের)।
   Main Worker-এর check-এর URL এখানে বসাবে না — এটা আলাদা check।

### 5. Script Properties বসাও

Apps Script editor-এ: gear icon **Project Settings** → নিচে
**Script properties** → **Add script property** দিয়ে একে একে:

| Property | Value |
|---|---|
| `FCM_PROJECT_ID` | JSON-এর `project_id` |
| `FCM_CLIENT_EMAIL` | JSON-এর `client_email` |
| `FCM_PRIVATE_KEY` | JSON-এর `private_key` value হুবহু, `\n` গুলো যেমন আছে তেমনই, চারপাশের quote ছাড়া |
| `DEVICE_TOKEN` | App থেকে copy করা token |
| `HEALTHCHECK_PING_URL` | নতুন healthchecks check-এর ping URL |
| `SIMULATE_ENABLED` | `false` (শুধু test-এর সময় `true`) |

**Save script properties** click করো। এই value গুলো project-এ editor
access থাকা যে কেউ দেখতে পারে — project কারো সঙ্গে share করবে না।
Script Properties কোনো vault নয়, এটা মাথায় রাখবে।

### 6. Authorize + trigger চালু করো (শেষ ধাপ, তোমার click)

1. Editor-এর উপরে function dropdown থেকে **`setupWatchdog`** select
   করো → **Run** click করো।
2. **Review permissions** আসবে → **pallobhasan62@gmail.com** select করো।
3. "Google hasn't verified this app" আসতে পারে (নিজের বানানো script
   বলে) → **Advanced** → **Go to Instaweather Apps Script Watchdog
   (unsafe)** → permission list দেখে **Allow**।
   শুধু তখনই Allow দেবে যখন project-টা তুমি নিজে এইমাত্র বানিয়েছ আর
   code এই folder-এরটাই। Password/OTP কোথাও type করতে হবে না এই
   ধাপে; Google নিজে login চাইলে সেটা Google-এর page-এই দেবে, chat-এ নয়।
4. নিচে Execution log-এ `setup: OK ... created one every-5-minutes
   trigger` দেখা উচিত। Missing property বললে Step 5 আবার দেখে
   `setupWatchdog` আবার Run করো।

### 7. যাচাই করো (কিছু পাঠানো ছাড়াই আগে)

Function dropdown থেকে একে একে Run করে log দেখো:

1. `selfTest` → `PASS` (health নিয়ম + payload shape, কিছু যায় না)।
2. `validateConfig` → সব property ঠিক আছে কিনা (value দেখায় না)।
3. `validateFcmAuth` → service account Google accept করেছে কিনা
   (push যায় না)।
4. `checkNow` → এখনই একবার health check; server healthy থাকলে কোনো
   push/email যাবে না, healthchecks ping যাবে।
5. `showStatus` → trigger ঠিক ১টা, state, email quota।
6. বামে clock icon **Triggers**: `checkWatchdog`, time-driven,
   every 5 minutes — একটাই থাকবে।
7. healthchecks.io-তে নতুন check-টা **Up** দেখাবে কয়েক মিনিটের মধ্যে।

### 8. Simulate test (আসল push + email, fixed template)

1. Script Property `SIMULATE_ENABLED` = `true` করে Save।
2. `simulateDownTest` Run করো। Phone-এ TEST body-সহ
   "Instaweather server problem" notification আসবে, Always-on অল্প
   সময়ের জন্য চালু হতে পারে (type আসল `server_down` বলেই — healthy
   health check নিজেই তা বন্ধ করে), আর asif.rana5c@gmail.com-এ TEST
   email যাবে। Spam folder-এ গেলে "Not spam" করে দাও, নাহলে আসল
   alert-ও spam-এ যাবে।
3. `simulateRecoveryTest` Run করো। Recovery TEST push + email আসবে।
4. **`SIMULATE_ENABLED` আবার `false` করে Save** — এটা ভুলবে না।
   (শুধু email পরীক্ষা করতে চাইলে `sendTestEmail`।)

Simulate episode state ছোঁয় না, তাই আসল outage পরে হলেও alert
আটকাবে না। পুরো ২-fail episode পথ আসল outage ছাড়া live test করা
যায় না (server নিজে বন্ধ করে test করার দরকার নেই); logic stub test-এ
যাচাই করা: ১ fail-এ alert নয়, ২য় fail-এ এক push + এক email, down
থাকলে duplicate নয়, recovery-তে এক `server_ok` + এক email।

---

## Quota হিসাব / Quota math (consumer Gmail account)

Google-এর প্রকাশিত সীমা (বদলাতে পারে): UrlFetch ২০,০০০/দিন, trigger
মোট runtime ৯০ মিনিট/দিন, email recipient ১০০/দিন, trigger ২০টা/script।

- Run: দিনে ২৪×১২ = **২৮৮ বার**।
- UrlFetch প্রতি run-এ ২টা (health + healthchecks ping) = **৫৭৬/দিন**।
  Push-এর দিনে প্রতি push-এ আরও ২টা (OAuth + FCM); hourly reminder
  ধরলেও সব মিলিয়ে ~৬৫০/দিন — সীমার প্রায় ৩%।
- Trigger runtime: প্রতি run সাধারণত কয়েক সেকেন্ড; ২ সেকেন্ড ধরলে
  ~১০ মিনিট/দিন, ১০ সেকেন্ড ধরলেও ৪৮ মিনিট — ৯০ মিনিটের নিচে।
  কিন্তু এই ৯০ মিনিট account-এর **সব** trigger মিলিয়ে; অন্য script
  থাকলে ভাগাভাগি হবে। Health fetch বারবার ঝুলে গেলে runtime বেশি
  খরচ হতে পারে — তখন healthchecks ping বন্ধ হয়ে সেটাই জানিয়ে দেবে।
- Email: episode প্রতি ২টা (down + recovery), flap guard হিসেবে
  দিনে সর্বোচ্চ ২০টা watchdog email; push এই guard-এ আটকায় না।

## Limit আর ঝুঁকি / Limits and risks (লুকানো নয়)

- **Detection সময়:** সাধারণত **৫–১২ মিনিট**। Fail ঠিক check-এর পরে
  হলে ২য় fail আসতে ~১০ মিনিট; cron-chain মরে কিন্তু HTTP বেঁচে
  থাকলে heartbeat stale হতে আরও ~৯০ সেকেন্ড পর্যন্ত লাগতে পারে।
  Trigger-এর সময় Google একটু random করে। Cloudflare watchdog
  (~১০০ সেকেন্ড) এর চেয়ে দ্রুত — এটা তার বিকল্প নয়, Cloudflare পুরো
  বন্ধের backup। দুটোই চললে একই episode-এ phone-এ দুবার বাজতে পারে
  (আগে Cloudflare, ~৫–১০ মিনিট পরে এটা) — জানা trade-off।
- **Google account ঝুঁকি:** account lock/suspend হলে, quota শেষ হলে,
  trigger delete হলে বা Apps Script নিজে down হলে এই পথ বন্ধ।
  healthchecks ping বন্ধ হওয়াই তখন signal (email)। FCM-ও Google-এরই,
  তাই Google-এর বড় outage-এ push আর email দুটোই আটকাতে পারে।
- **Token stale:** token বদলালে `DEVICE_TOKEN` নিজে update না করলে
  push যাবে না (email তখনও যাবে, তাতে push fail-এর কারণ লেখা থাকবে)।
- **Phone দিক:** force-stop / DND / offline থাকলে push পৌঁছাবে না —
  সব পথেই একই limit। TTL ১৫ মিনিট, তারপর hourly reminder আবার চেষ্টা
  করে।
- **Email:** দেরি হতে পারে, spam-এ যেতে পারে, popup নাও হতে পারে।
  Email backup signal, মূল alert push + app-এর নিজের check।
- **Secret:** private key Script Properties-এ থাকে; project share
  করলে বা account compromise হলে key ফাঁস হতে পারে। Dedicated
  service account + একটাই role বলে ক্ষতি সীমিত: ওই project-এ push
  পাঠানো পর্যন্তই। ফাঁস সন্দেহ হলে GCP-তে key delete করে নতুন বসাও।

## বন্ধ করা / Turning it off

- Editor-এ `removeWatchdogTrigger` Run করো, অথবা Triggers page থেকে
  trigger delete করো।
- পুরো access তুলতে: `myaccount.google.com/permissions`-এ
  "Instaweather Apps Script Watchdog"-এর access remove করো।
- Service-account key বাতিল করতে: GCP → IAM & Admin → Service
  Accounts → ওই account → Keys → key delete।

## Files

- `Code.gs` — পুরো watchdog (fixed template, secret শুধু Script
  Properties থেকে)।
- `appsscript.json` — manifest: timezone Asia/Dhaka, ৩টা scope মাত্র।
- এই `README.md`।

Deploy/commit এখান থেকে হয়নি — project তুমি নিজে বানিয়ে paste করে
authorize করলেই চালু হবে। Nothing here is deployed or committed; it
goes live only when you create the project, paste the files, set the
properties and click Allow in your own account.
