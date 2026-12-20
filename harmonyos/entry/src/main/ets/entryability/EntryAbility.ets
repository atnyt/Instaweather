import { AbilityConstant, UIAbility, Want } from '@kit.AbilityKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { window } from '@kit.ArkUI';
import { scheduleWeatherWork } from '../weather/WeatherEngine';

export default class EntryAbility extends UIAbility {
  onCreate(want: Want, launchParam: AbilityConstant.LaunchParam): void {
    hilog.info(0x0000, 'Abohawa', 'EntryAbility onCreate');
    scheduleWeatherWork(this.context);
  }
  onWindowStageCreate(windowStage: window.WindowStage): void {
    windowStage.loadContent('pages/Index', (err) => {
      if (err.code) hilog.error(0x0000, 'Abohawa', 'loadContent failed %{public}s', JSON.stringify(err));
    });
  }
}
