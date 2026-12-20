import { WorkSchedulerExtensionAbility, workScheduler } from '@kit.BackgroundTasksKit';
import { checkWeatherAndAlert } from '../weather/WeatherEngine';

export default class WeatherWorkAbility extends WorkSchedulerExtensionAbility {
  onWorkStart(work: workScheduler.WorkInfo): void {
    checkWeatherAndAlert(this.context);
  }
  onWorkStop(work: workScheduler.WorkInfo): void {}
}
