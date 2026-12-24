import { Want } from '@kit.AbilityKit';
import { formBindingData, FormExtensionAbility, formInfo, formProvider } from '@kit.FormKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { appendLog, fetchWeatherQuick, notifyNow, nowText, recordWake } from '../test/TestLog';

// Widget wake test.
// Official limits: setFormNextRefreshTime minimum 5 minutes, maximum
// 50 periodic updates per widget per day, and this process is cleared
// after 10 seconds of inactivity. So each wake must do its work fast:
// log, quick weather fetch, try notification, update card, re-arm.
export default class EntryFormAbility extends FormExtensionAbility {
  onAddForm(want: Want): formBindingData.FormBindingData {
    const formId: string = want.parameters?.[formInfo.FormParam.IDENTITY_KEY] as string;
    hilog.info(0x0000, 'NativeTest', 'onAddForm %{public}s', formId);
    appendLog(this.context, 'widget added, arming 5 min chain');
    this.armNext(formId);
    const data: Record<string, string> = {
      'title': 'Instaweather Test',
      'detail': 'Widget armed ' + nowText()
    };
    return formBindingData.createFormBindingData(data);
  }

  onUpdateForm(formId: string): void {
    hilog.info(0x0000, 'NativeTest', 'onUpdateForm %{public}s', formId);
    this.handleWake(formId);
  }

  onRemoveForm(formId: string): void {
    appendLog(this.context, 'widget removed');
  }

  onFormEvent(formId: string, message: string): void {
    appendLog(this.context, 'widget tapped');
    this.handleWake(formId);
  }

  private armNext(formId: string): void {
    formProvider.setFormNextRefreshTime(formId, 5).then(() => {
      appendLog(this.context, 'next widget wake armed +5 min');
    }).catch(() => {
      appendLog(this.context, 'arm next wake FAILED (quota or system)');
    });
  }

  private async handleWake(formId: string): Promise<void> {
    await recordWake(this.context, 'widget');
    const weather: string = await fetchWeatherQuick();
    await appendLog(this.context, weather);
    const note: string = await notifyNow(this.context, 'Instaweather native test',
      'Widget woke at ' + nowText() + '. ' + weather);
    await appendLog(this.context, note);
    try {
      const data: Record<string, string> = {
        'title': 'Instaweather Test',
        'detail': 'Last wake ' + nowText() + '\n' + weather
      };
      await formProvider.updateForm(formId, formBindingData.createFormBindingData(data));
    } catch (e) {
      await appendLog(this.context, 'widget card update FAILED');
    }
    this.armNext(formId);
  }
}
