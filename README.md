# Instaweather

আসিফের ব্যক্তিগত Instaweather অ্যাপ। Huawei Mate 60 Pro Plus, HarmonyOS 7-এর জন্য বানানো।
পুরো ঢাকা জেলা, বাংলাদেশের আবহাওয়া।

## অ্যাপটা কী করে

- একটাই মূল লোকেশন। Location একবার ON করে আপডেট করলে সেই জায়গা সেভ হয়ে থাকে।
- তারপর Location OFF থাকলেও internet থেকে ওই জায়গারই আবহাওয়া আসে।
- Location ON অবস্থায় অন্য জায়গায় গেলে (২ কিমি-র বেশি সরে গেলে) মূল লোকেশন নিজে থেকেই নতুন জায়গায় বদলে যায়, শুধু নতুন জায়গার আপডেট আসে।
- Notification শুধুমাত্র হঠাৎ আবহাওয়া বদলালে আসে। তখন সবসময় পপআপ + সাউন্ড, রাতেও। Silent notification কখনোই না।
- এমনিতে কোনো routine বা সকাল-রাতের summary notification আসে না।

কখন অ্যালার্ট আসবে: হঠাৎ বৃষ্টি শুরু বা থামা, বজ্রঝড়, ভারী বৃষ্টি, তাপমাত্রা ৩°C বা বেশি বদল, প্রচণ্ড গরম অনুভূত হওয়া, ঝড়ো হাওয়া, ঘন কুয়াশা, বাতাস খুব খারাপ (AQI 150-এর বেশি)।
একই ধরনের অ্যালার্ট ২ ঘণ্টার মধ্যে আবার আসে না, তবে বিপদ বাড়লে আবার আসে।

তথ্যের উৎস: Open-Meteo (free, API key লাগে না) — forecast + air quality।

## দুইটা version

### 1. android/ — APK version (এখনই ব্যবহারযোগ্য)
HarmonyOS 7-এ Android অ্যাপ DroiTong / EasyAbroad container দিয়ে চলে, এই APK-টা সেভাবেই চলবে।
প্রতি ১৫ মিনিটে background চেক (exact alarm + backup repeating alarm), ফোন restart হলেও আবার চালু হয়।

Install: `instaweather.apk` ফাইলটা ফোনে নিয়ে install করো। আগের version থাকলে একই package বলে update হয়ে যাবে।

### 2. harmonyos/ — Native HarmonyOS (ArkTS) version
Huawei-র নিজের built-in অ্যাপের মতো চলার জন্য native ArkTS project, DevEco Studio-তে খোলার জন্য তৈরি।
এটা এখান থেকে signed installable HAP বানানো যায়নি, কারণ:
- HarmonyOS-এ শুধু signed HAP install হয়। Debug certificate আর profile AppGallery Connect থেকে নিতে হয়, তোমার Huawei developer account দিয়ে।
- Debug profile-এ তোমার ফোনটা device হিসেবে register করা থাকতে হয়।
- Command Line Tools download-এর জন্যও Huawei developer account লাগে।

Native version চালাতে হলে:
1. Windows/Mac কম্পিউটারে DevEco Studio install করো (developer.huawei.com থেকে)।
2. এই `harmonyos/` folder-টা DevEco Studio-তে open করো।
3. Huawei ID দিয়ে sign in করো, ফোনটা USB দিয়ে connect করো।
4. File → Project Structure → Signing Configs → Automatically generate signature ON করো।
5. Run চাপ দিলে অ্যাপটা তোমার ফোনে install হয়ে যাবে।

একটা সৎ সীমাবদ্ধতা: native HarmonyOS-এ background deferred task system নিজে নিয়ন্ত্রণ করে, সবচেয়ে সক্রিয় অ্যাপের জন্যও কমপক্ষে প্রায় ২ ঘণ্টা পরপর। মানে native version-এ ১৫ মিনিট পরপর চেক system দেবে না। সত্যিকারের তাৎক্ষণিক অ্যালার্টের জন্য Push Kit server push লাগবে (server থেকে পাঠানো), যার জন্য AppGallery Connect-এ Push Kit enable আর একটা ছোট server লাগবে। APK version-এ ১৫ মিনিটের চেক alarm দিয়ে করা যায়, তাই এখনকার জন্য APK version-টাই বেশি কাজের।

## Huawei সেটআপ — একবার করলেই হবে

ফোন যেন অ্যাপটা background-এ বন্ধ করে না দেয়:
1. Notification Allow করো। Gentle notifications বন্ধ রাখো, নাহলে পপআপ আর সাউন্ড আসবে না।
2. Settings → Battery → App launch → Instaweather → Manage automatically বন্ধ, তারপর Auto-launch, Secondary launch, Run in background — তিনটাই ON।
3. Battery → Unrestricted রাখো।
4. Exact alarm অনুমতি দাও (অ্যাপের ভিতরে বাটন আছে)।
5. Location একবার ON করে অ্যাপে লোকেশন আপডেট করো, তারপর OFF রাখলেও চলবে।
6. Recent apps থেকে অ্যাপটা swipe করে বন্ধ কোরো না।
7. অ্যাপের ভিতরে টেস্ট নোটিফিকেশন বাটনে চাপ দিয়ে পপআপ আর সাউন্ড যাচাই করো।

## সীমাবদ্ধতা (সৎভাবে)

- বাংলাদেশে Open-Meteo-র ১৫ মিনিটের বৃষ্টির তথ্য hourly তথ্য থেকে হিসাব করা, স্থানীয় rain radar নয়। তাই বৃষ্টি ঠিক কোন মিনিটে শুরু হবে তা ১০০% নিশ্চিত বলা যায় না।
- APK version container-এ (DroiTong/EasyAbroad) চললে background অ্যালার্ট আটকে যেতে পারে। উপরের Huawei সেটআপ করলে ঝুঁকি কমে, তবু আসল ফোনে ব্যবহার করে যাচাই করতে হবে।
- Debug keystore দিয়ে sign করা, ব্যক্তিগত ব্যবহারের জন্য ঠিক আছে, Play Store-এর জন্য নয়।
- জায়গার নাম internet reverse geocode (Nominatim, বাংলা) থেকে আসে; ব্যর্থ হলে ৬৪ জেলার মধ্যে সবচেয়ে কাছের জেলা দেখায়। Android Geocoder ব্যবহার করা হয় না, কারণ HarmonyOS container-এ সেটা মুন্সিগঞ্জের বদলে বিভাগের নাম 'ঢাকা' দিত (v1.3-এ ঠিক করা)।
- লোকেশন আপডেটে fresh GPS/network fix নেওয়া হয় (সর্বোচ্চ ২০ সেকেন্ড, সবচেয়ে accurate-টা); fix না পেলে ভুল জায়গা সেভ না করে error দেখায়, আগের লোকেশন থাকে। Background-এ জায়গা বদল শুধু সাম্প্রতিক (১৫ মিনিটের মধ্যে) ও accurate (২০০ মিটারের মধ্যে) fix-এ হয়।

## Build (APK)

`android/build.sh` চালালে APK তৈরি হয়। JDK 17 আর Android SDK build-tools 34 লাগে।

## Auto update (v1.4 থেকে)

- অ্যাপ খুললে আর background চেকে (সর্বোচ্চ ৬ ঘণ্টায় একবার) অ্যাপ GitHub-এর `version.json` দেখে নতুন version আছে কিনা যাচাই করে।
- নতুন version থাকলে একবার সাউন্ডসহ পপআপ notification আসে, আর অ্যাপে বেগুনি "নতুন আপডেট আছে — আপডেট করো" বাটন দেখায়।
- বাটনে চাপ দিলে APK ডাউনলোড হয়ে install-এর পর্দা খোলে। প্রথমবার "Allow install from this app" অনুমতি চাইতে পারে, সেটা ON করে দিলেই হবে।
- APK-টা repo-তে `releases/instaweather.apk.b64` হিসেবে (base64 text) রাখা আছে, অ্যাপ ডাউনলোড করে নিজে decode করে।
- Setup অংশে "আপডেট চেক করো" বাটনও আছে, এখনকার version সহ।
- নতুন version প্রকাশ করতে: versionCode বাড়িয়ে build করে `releases/instaweather.apk.b64` আর `version.json` update করে push করলেই হবে।
