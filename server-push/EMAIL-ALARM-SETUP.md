# Email alarm (Cloudflare পুরো বন্ধ হলে) — একবারের setup কাজ

কারণ: বাইরের service-এর account তোমার নিজের email দিয়ে খুলতে হয়,
আমি তোমার হয়ে account খুলতে পারি না (email verification তোমার কাছে যাবে)।

1. https://healthchecks.io — Sign up with tomar nijer email, email verify করো।
2. Add Check: নাম Instaweather server, Period 5 minutes, Grace 5 minutes।
3. Check-এর ping URL copy করো (https://hc-ping.com/xxxx আকারের)।
4. Cloudflare dashboard -> Workers -> instaweather-push -> Settings ->
   Variables and Secrets -> Add secret: নাম HEALTHCHECK_URL, value ওই ping URL।
5. Server প্রতি weather check-এর পর (সাধারণত ৫ মিনিটে একবার) ping পাঠাবে (code-এ বসানো আছে)।
   Ping বন্ধ হলেই healthchecks.io tomar nijer emailএ email পাঠাবে।

Limit: email আসতে কয়েক মিনিট দেরি হতে পারে, Gmail popup নাও হতে পারে,
spam-এ যেতে পারে। Email থেকে app-এ সরাসরি জানানো যায় না; app খুললেই
app নিজে server check করে Always-on on করে নেবে।
