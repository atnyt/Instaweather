import { common } from '@kit.AbilityKit';
import { notificationManager } from '@kit.NotificationKit';
import { appendLog, batteryText, clearLog, publishReminderIn, readLog } from '../test/TestLog';

// Small native test page. No continuous task is requested: HarmonyOS
// has no honest continuous-task type for weather polling (dataTransfer
// needs real transfer + progress, location needs real fixes,
// taskKeeping is ACL-restricted). Faking a type can get the app
// suspended, so this test measures widget wake + reminder instead.
@Entry
@Component
struct Index {
  @State log: string = 'Loading log...';
  @State status: string = '';

  async aboutToAppear(): Promise<void> {
    await this.refreshLog();
  }

  async refreshLog(): Promise<void> {
    const context: common.UIAbilityContext = this.getUIContext().getHostContext() as common.UIAbilityContext;
    this.log = await readLog(context);
  }

  async startTest(): Promise<void> {
    const context: common.UIAbilityContext = this.getUIContext().getHostContext() as common.UIAbilityContext;
    try {
      await notificationManager.requestEnableNotification(context);
      this.status = 'Notification allowed.';
    } catch (e) {
      this.status = 'Notification NOT allowed. Allow it, then start again.';
    }
    await appendLog(context, 'TEST START, battery ' + batteryText());
    const reminder: string = await publishReminderIn(context, 180);
    await appendLog(context, reminder);
    this.status = this.status + ' Reminder in 3 min. Now remove app + lock screen. ' +
      'Also add the home-screen widget for the 5-min wake test.';
    await this.refreshLog();
  }

  build() {
    Scroll() {
      Column() {
        Text('Instaweather Native Test')
          .fontSize(24)
          .fontWeight(FontWeight.Bold)
          .fontColor(Color.White)
        Text('Widget wake every 5 min (max 50/day) + reminder alert in 3 min. ' +
          'No continuous task: no honest weather type exists.')
          .fontSize(14)
          .fontColor(Color.White)
          .margin({ top: 8 })
        Button('Start test (reminder +3 min)')
          .width('100%')
          .height(52)
          .margin({ top: 20 })
          .onClick(() => {
            this.startTest();
          })
        Button('Refresh log')
          .width('100%')
          .height(52)
          .margin({ top: 12 })
          .onClick(() => {
            this.refreshLog();
          })
        Button('Clear log')
          .width('100%')
          .height(52)
          .margin({ top: 12 })
          .onClick(async () => {
            const context: common.UIAbilityContext =
              this.getUIContext().getHostContext() as common.UIAbilityContext;
            await clearLog(context);
            await this.refreshLog();
          })
        Text(this.status)
          .fontSize(14)
          .fontColor(Color.White)
          .margin({ top: 16 })
        Text(this.log)
          .fontSize(13)
          .fontColor(Color.White)
          .margin({ top: 16 })
      }
      .width('100%')
      .padding(20)
    }
    .width('100%')
    .height('100%')
    .backgroundColor(Color.Black)
  }
}
