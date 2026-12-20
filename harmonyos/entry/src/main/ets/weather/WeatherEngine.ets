import { common } from '@kit.AbilityKit';
import { http } from '@kit.NetworkKit';
import { notificationManager } from '@kit.NotificationKit';
import { reminderAgentManager, workScheduler } from '@kit.BackgroundTasksKit';
import { preferences } from '@kit.ArkData';
import { BusinessError } from '@kit.BasicServicesKit';

const BUNDLE = 'com.asif.abohawa';

export function conditionBn(code: number): string {
  if (code === 0) return 'পরিষ্কার আকাশ';
  if (code === 1) return 'প্রায় পরিষ্কার';
  if (code === 2) return 'আংশিক মেঘলা';
  if (code === 3) return 'মেঘলা';
  if (code === 45 || code === 48) return 'কুয়াশা';
  if (code >= 51 && code <= 55) return 'গুঁড়ি গুঁড়ি বৃষ্টি';
  if (code === 61) return 'হালকা বৃষ্টি';
  if (code === 63) return 'মাঝারি বৃষ্টি';
  if (code === 65) return 'ভারী বৃষ্টি';
  if (code >= 80 && code <= 81) return 'বৃষ্টির ঝাপটা';
  if (code === 82) return 'ভারী বৃষ্টির ঝাপটা';
  if (code === 95) return 'বজ্রঝড়';
  if (code === 96 || code === 99) return 'শিলাসহ বজ্রঝড়';
  return 'আবহাওয়া বদলাচ্ছে';
}

export async function scheduleWeatherWork(context: common.Context): Promise<void> {
  // HarmonyOS deferred tasks: system-controlled frequency (active apps min ~2h).
  // For true 15-minute checks use Push Kit server push (see README) or the APK route.
  try {
    const info: workScheduler.WorkInfo = {
      workId: 2001,
      bundleName: BUNDLE,
      abilityName: 'WeatherWorkAbility',
      networkType: workScheduler.NetworkType.NETWORK_TYPE_ANY,
      isRepeat: true,
      repeatCycleTime: 2 * 60 * 60 * 1000
    };
    workScheduler.startWork(info);
  } catch (e) { /* already scheduled or restricted */ }
}

export async function notifySuddenChange(context: common.Context, title: string, body: string): Promise<void> {
  // Agent reminder with SOCIAL_COMMUNICATION slot: heads-up + sound, never silent.
  try {
    await notificationManager.requestEnableNotification(context);
  } catch (e) {}
  const req: reminderAgentManager.ReminderRequestTimer = {
    reminderType: reminderAgentManager.ReminderType.REMINDER_TYPE_TIMER,
    triggerTimeInSeconds: 1,
    title: title,
    content: body,
    notificationId: 1001,
    slotType: notificationManager.SlotType.SOCIAL_COMMUNICATION,
    wantAgent: { pkgName: BUNDLE, abilityName: 'EntryAbility' },
    maxScreenWantAgent: { pkgName: BUNDLE, abilityName: 'EntryAbility' }
  };
  await reminderAgentManager.publishReminder(req);
}

async function httpGet(url: string): Promise<string> {
  const req = http.createHttp();
  const res = await req.request(url, { method: http.RequestMethod.GET, connectTimeout: 12000, readTimeout: 15000 });
  req.destroy();
  return res.result as string;
}

export async function checkWeatherAndAlert(context: common.Context): Promise<string> {
  const store = await preferences.getPreferences(context, 'abohawa');
  const lat = await store.get('lat', 23.8103) as number;
  const lon = await store.get('lon', 90.4125) as number;
  const place = await store.get('place', 'ঢাকা') as string;
  try {
    const url = 'https://api.open-meteo.com/v1/forecast?latitude=' + lat + '&longitude=' + lon +
      '&current=temperature_2m,apparent_temperature,is_day,precipitation,weather_code,wind_speed_10m,wind_gusts_10m' +
      '&hourly=temperature_2m,precipitation_probability,precipitation,weather_code,wind_gusts_10m' +
      '&minutely_15=precipitation,weather_code&daily=temperature_2m_max,temperature_2m_min' +
      '&timezone=Asia%2FDhaka&forecast_days=2';
    const root = JSON.parse(await httpGet(url)) as Record<string, Object>;
    const cur = root['current'] as Record<string, number>;
    const temp = cur['temperature_2m'];
    const feels = cur['apparent_temperature'];
    const code = cur['weather_code'];
    const precip = cur['precipitation'];
    const gust = cur['wind_gusts_10m'];
    const hourly = root['hourly'] as Record<string, Array<number>>;
    const probs = hourly['precipitation_probability'];
    const codes = hourly['weather_code'];
    let rainProb = 0; let thunderNext = false;
    const nowHour = new Date().getHours();
    for (let i = nowHour; i < Math.min(nowHour + 3, probs.length); i++) {
      if (probs[i] > rainProb) rainProb = probs[i];
      if (codes[i] >= 95) thunderNext = true;
    }
    const hasPrev = await store.has('lastTemp');
    const lastTemp = await store.get('lastTemp', temp) as number;
    const lastCode = await store.get('lastCode', code) as number;
    const isRain = (c: number): boolean => (c >= 51 && c <= 67) || (c >= 80 && c <= 82) || c >= 95;
    const nowRaining = isRain(code) || precip >= 0.1;
    const wasRaining = isRain(lastCode);
    const alerts: Array<string> = [];
    if (code >= 95) alerts.push('⛈️ এখন বজ্রঝড় হচ্ছে। নিরাপদ জায়গায় যাও।');
    else if (thunderNext) alerts.push('⛈️ আগামী ২ ঘণ্টায় বজ্রঝড় আসতে পারে।');
    if (!nowRaining && rainProb >= 60) alerts.push('🌧️ হঠাৎ বৃষ্টি আসছে। সম্ভাবনা ' + rainProb + '%। ছাতা নাও।');
    if (nowRaining && !wasRaining && hasPrev) alerts.push('🌧️ বৃষ্টি শুরু হয়ে গেছে।');
    if (wasRaining && !nowRaining && rainProb < 30 && hasPrev) alerts.push('🌤️ বৃষ্টি থেমেছে।');
    if (code === 65 || code === 82) alerts.push('🌧️ ভারী বৃষ্টি হচ্ছে। রাস্তায় পানি জমতে পারে।');
    if (hasPrev && Math.abs(temp - lastTemp) >= 3) alerts.push('🌡️ তাপমাত্রা হঠাৎ বদলেছে। এখন ' + Math.round(temp) + '°C, আগে ' + Math.round(lastTemp) + '°C।');
    if (feels >= 38) alerts.push('🥵 প্রচণ্ড গরম লাগছে। অনুভূত ' + Math.round(feels) + '°C।');
    if (gust >= 40) alerts.push('💨 ঝড়ো হাওয়া। ঝাপটা ঘণ্টায় প্রায় ' + Math.round(gust) + ' কিমি।');
    if ((code === 45 || code === 48) && lastCode !== 45 && lastCode !== 48) alerts.push('🌫️ ঘন কুয়াশা পড়েছে। সাবধানে চলো।');
    await store.put('lastTemp', temp); await store.put('lastCode', code);
    await store.put('uiTemp', Math.round(temp)); await store.put('uiCond', conditionBn(code));
    await store.put('uiRain', rainProb); await store.flush();
    if (alerts.length > 0 && hasPrev) {
      await notifySuddenChange(context, '⚠️ আবহাওয়া হঠাৎ বদলেছে',
        alerts.join('\n') + '\n📍 ' + place + ' • এখন ' + Math.round(temp) + '°C, ' + conditionBn(code));
      return 'alert';
    }
    return 'ok';
  } catch (e) {
    return 'error';
  }
}
