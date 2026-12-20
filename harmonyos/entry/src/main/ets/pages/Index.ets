import { geoLocationManager } from '@kit.LocationKit';
import { preferences } from '@kit.ArkData';
import { common } from '@kit.AbilityKit';
import { checkWeatherAndAlert, notifySuddenChange, scheduleWeatherWork } from '../weather/WeatherEngine';

@Entry
@Component
struct Index {
  @State place: string = 'ঢাকা';
  @State temp: string = '—';
  @State cond: string = 'তথ্য লোড হচ্ছে...';
  @State status: string = '';

  async aboutToAppear(): Promise<void> {
    const context = this.getUIContext().getHostContext() as common.UIAbilityContext;
    scheduleWeatherWork(context);
    await this.refresh();
  }
  async refresh(): Promise<void> {
    const context = this.getUIContext().getHostContext() as common.UIAbilityContext;
    await checkWeatherAndAlert(context);
    const store = await preferences.getPreferences(context, 'abohawa');
    this.place = await store.get('place', 'ঢাকা') as string;
    this.temp = (await store.get('uiTemp', '—')).toString();
    this.cond = await store.get('uiCond', 'তথ্য এখনো আসেনি') as string;
  }
  // NOTE (v1.3 Android fix, apply here too): place name must come from internet
  // reverse geocode (Nominatim, Bangla) with 64-district fallback; system geocoder
  // returned division name "ঢাকা" for Munshiganj. Only save on a fresh accurate fix;
  // on failure keep old location and show error, never claim default Dhaka as success.
  async updateLocation(): Promise<void> {
    const context = this.getUIContext().getHostContext() as common.UIAbilityContext;
    try {
      const loc = await geoLocationManager.getCurrentLocation();
      const store = await preferences.getPreferences(context, 'abohawa');
      await store.put('lat', loc.latitude);
      await store.put('lon', loc.longitude);
      await store.put('place', loc.latitude.toFixed(4) + ', ' + loc.longitude.toFixed(4));
      await store.flush();
      this.status = 'মূল লোকেশন সেট হয়েছে। এখন লোকেশন OFF রাখলেও এই জায়গার আপডেট আসবে।';
      await this.refresh();
    } catch (e) {
      this.status = 'লোকেশন পাওয়া যায়নি। Location ON করে আবার চেষ্টা করো।';
    }
  }

  build() {
    Column() {
      Text('📍 ' + this.place).fontSize(20).fontColor(Color.White).fontWeight(FontWeight.Bold)
      Text(this.temp + '°').fontSize(96).fontColor(Color.White)
      Text(this.cond).fontSize(20).fontColor(Color.White).fontWeight(FontWeight.Bold)
      Button('📍 লোকেশন আপডেট করো').width('100%').height(56).margin({ top: 24 })
        .backgroundColor('#0B4F6C').onClick(() => { this.updateLocation(); })
      Button('🔄 এখনই আবহাওয়া চেক করো').width('100%').height(56).margin({ top: 12 })
        .backgroundColor('#1B8A5A').onClick(() => { this.refresh(); })
      Button('🔔 টেস্ট নোটিফিকেশন (সাউন্ডসহ)').width('100%').height(56).margin({ top: 12 })
        .backgroundColor('#E07B00').onClick(async () => {
          const context = this.getUIContext().getHostContext() as common.UIAbilityContext;
          await notifySuddenChange(context, '⚠️ টেস্ট অ্যালার্ট', 'হঠাৎ আবহাওয়া বদলালে এভাবেই সাউন্ডসহ পপআপ আসবে।');
        })
      Text(this.status).fontSize(14).fontColor(Color.White).margin({ top: 16 })
      Text('Notification শুধু হঠাৎ আবহাওয়া বদলালে আসবে, সাউন্ড আর পপআপসহ। এমনিতে কিছু আসবে না।')
        .fontSize(14).fontColor(Color.White).margin({ top: 24 })
    }
    .width('100%').height('100%').padding(20)
    .linearGradient({ angle: 180, colors: [['#0B6FA4', 0.0], ['#7EC8E3', 1.0]] })
  }
}
