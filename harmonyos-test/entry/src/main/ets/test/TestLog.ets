import { common } from '@kit.AbilityKit';
import { preferences } from '@kit.ArkData';
import { http } from '@kit.NetworkKit';
import { notificationManager } from '@kit.NotificationKit';
import { reminderAgentManager } from '@kit.BackgroundTasksKit';
import { batteryInfo } from '@kit.BasicServicesKit';

export const BUNDLE: string = 'com.asif.abohawa.test';
const STORE: string = 'native_test';
// Saved Munshiganj place (same default as the Android app server sync).
const LAT: number = 23.5596;
const LON: number = 90.5268;

export function nowText(): string {
  const d: Date = new Date();
  const p = (n: number): string => n < 10 ? '0' + n : '' + n;
  return p(d.getHours()) + ':' + p(d.getMinutes()) + ':' + p(d.getSeconds());
}

export function batteryText(): string {
  try {
    return batteryInfo.batterySOC + '%';
  } catch (e) {
    return 'unknown';
  }
}

export async function appendLog(context: common.Context, line: string): Promise<void> {
  try {
    const store: preferences.Preferences = await preferences.getPreferences(context, STORE);
    const old: string = await store.get('log', '') as string;
    const lines: Array<string> = old.length > 0 ? old.split('\n') : [];
    lines.push(nowText() + ' ' + line);
    while (lines.length > 60) {
      lines.shift();
    }
    await store.put('log', lines.join('\n'));
    await store.flush();
  } catch (e) {
    // Logging must never crash the test itself.
  }
}

export async function readLog(context: common.Context): Promise<string> {
  try {
    const store: preferences.Preferences = await preferences.getPreferences(context, STORE);
    const log: string = await store.get('log', '') as string;
    const maxGap: number = await store.get('maxGapSec', 0) as number;
    const wakes: number = await store.get('wakeCount', 0) as number;
    return 'Wakes: ' + wakes + '  Max gap: ' + maxGap + 's  Battery: ' + batteryText() + '\n' + log;
  } catch (e) {
    return 'Log read failed';
  }
}

export async function clearLog(context: common.Context): Promise<void> {
  try {
    const store: preferences.Preferences = await preferences.getPreferences(context, STORE);
    await store.put('log', '');
    await store.put('wakeCount', 0);
    await store.put('maxGapSec', 0);
    await store.put('lastWakeMs', 0);
    await store.flush();
  } catch (e) {
  }
}

// Records a widget wake and updates wake count + max gap truthfully.
export async function recordWake(context: common.Context, source: string): Promise<void> {
  try {
    const store: preferences.Preferences = await preferences.getPreferences(context, STORE);
    const nowMs: number = Date.now();
    const lastMs: number = await store.get('lastWakeMs', 0) as number;
    const wakes: number = await store.get('wakeCount', 0) as number;
    let maxGap: number = await store.get('maxGapSec', 0) as number;
    if (lastMs > 0) {
      const gap: number = Math.round((nowMs - lastMs) / 1000);
      if (gap > maxGap) {
        maxGap = gap;
      }
      await appendLog(context, source + ' wake, gap ' + gap + 's, battery ' + batteryText());
    } else {
      await appendLog(context, source + ' first wake, battery ' + batteryText());
    }
    await store.put('lastWakeMs', nowMs);
    await store.put('wakeCount', wakes + 1);
    await store.put('maxGapSec', maxGap);
    await store.flush();
  } catch (e) {
  }
}

// Quick Open-Meteo fetch, short timeouts so it can finish inside the
// widget's 10-second process life. Returns a short truthful result.
export async function fetchWeatherQuick(): Promise<string> {
  const req: http.HttpRequest = http.createHttp();
  try {
    const url: string = 'https://api.open-meteo.com/v1/forecast?latitude=' + LAT + '&longitude=' + LON +
      '&current=temperature_2m,weather_code&timezone=Asia%2FDhaka';
    const res: http.HttpResponse = await req.request(url, {
      method: http.RequestMethod.GET,
      connectTimeout: 4000,
      readTimeout: 4000
    });
    req.destroy();
    const root: Record<string, Object> = JSON.parse(res.result as string) as Record<string, Object>;
    const cur: Record<string, number> = root['current'] as Record<string, number>;
    return 'weather ok ' + cur['temperature_2m'] + 'C code ' + cur['weather_code'];
  } catch (e) {
    try {
      req.destroy();
    } catch (e2) {
    }
    return 'weather FAILED';
  }
}

// Immediate notification with sound on the social slot. Used from the
// widget wake; whether the system allows it from that callback is
// exactly what the phone test must prove. Result is logged, not assumed.
export async function notifyNow(context: common.Context, title: string, body: string): Promise<string> {
  try {
    const request: notificationManager.NotificationRequest = {
      id: 2001,
      notificationSlotType: notificationManager.SlotType.SOCIAL_COMMUNICATION,
      content: {
        notificationContentType: notificationManager.ContentType.NOTIFICATION_CONTENT_BASIC_TEXT,
        normal: {
          title: title,
          text: body
        }
      }
    };
    await notificationManager.publish(request);
    return 'notification publish ok';
  } catch (e) {
    return 'notification publish FAILED';
  }
}

// Scheduled alert via Reminder Agent: the system shows it even if the
// app process is gone. Content is preset; it cannot fetch weather at
// fire time. Max 30 valid reminders for a regular app.
export async function publishReminderIn(context: common.Context, seconds: number): Promise<string> {
  try {
    const req: reminderAgentManager.ReminderRequestTimer = {
      reminderType: reminderAgentManager.ReminderType.REMINDER_TYPE_TIMER,
      triggerTimeInSeconds: seconds,
      title: 'Instaweather native test',
      content: 'Scheduled alert fired. If you heard sound while locked, reminder path works.',
      notificationId: 2002,
      slotType: notificationManager.SlotType.SOCIAL_COMMUNICATION,
      wantAgent: { pkgName: BUNDLE, abilityName: 'EntryAbility' },
      maxScreenWantAgent: { pkgName: BUNDLE, abilityName: 'EntryAbility' }
    };
    const id: number = await reminderAgentManager.publishReminder(req);
    return 'reminder armed id ' + id + ' in ' + seconds + 's';
  } catch (e) {
    return 'reminder FAILED (permission, category control, or limit)';
  }
}
