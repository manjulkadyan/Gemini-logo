# Unblend

An Android app that takes the visible AI mark off images and videos, fully offline.

## What it does

- **Exact removal.** Finds the visible Gemini mark and reverses the blend, so the original pixels come
  back rather than a blurry patch. The app says plainly whether a mark was removed exactly or partly
  filled by estimate, and can show which pixels were estimated.
- **Works on edited copies.** Besides the fixed layouts of untouched downloads, it searches resized
  copies (any scale) and cropped copies, which is where most one-tap removers fail.
- **Video.** Finds the static mark across frames of a Gemini/Veo clip and reverses the blend on every
  frame on the GPU (Media3 Transformer). Sound is kept. Copies go to `Movies/Unblend`.
- **Brush.** Paint over anything the auto pass missed and it is filled from the surroundings.
- **Batch and share sheet.** Pick up to 20 images or videos, or share them to Unblend from any app.
  Review each, then save copies to `Pictures/Unblend`. Originals are never changed.
- **Private.** Images and videos are cleaned on the phone and never uploaded. No account, Photo
  Picker only (no storage permission). The app uses the network only for ads, Pro purchases,
  usage analytics and crash reports.
- **Free and Pro.** Free users get a daily number of saves, can watch a rewarded ad for one more
  save, and see ads. Unblend Pro (RevenueCat) removes the daily limit and all ads.

Only the visible mark is touched. Invisible SynthID watermarks and C2PA Content Credentials stay in the
file on purpose, and the app tells people the image is still AI-made before their first save.

## Screens

Built from the Unblend design system (neutral grey chrome, rubylith red for the mark, blue for restored
pixels, IBM Plex Sans): home, queue, editor (mark found, no mark, brush, compare, show changes), save
sheet, batch progress, results, saved and failed snackbars, settings and the free-saves sheet. Light and
dark themes follow the system or the setting.

## Project layout

| Module | What it holds |
| --- | --- |
| `core` | Pure Kotlin engine (`WatermarkEraser`, `WatermarkDetector`, `AlphaUnblender`, `Inpainter`). No Android dependencies, unit tested on the JVM. |
| `app` | Jetpack Compose UI, video removal (`UnblendEffect`, `VideoRemover`), saving and settings. |

### How detection works

1. Try the known logo layouts (size and margin) of untouched downloads and of Veo video frames,
   allowing a couple of pixels of drift.
2. If none fits well, search uniformly resized layouts at every logo size, then scan the native sizes
   near the corner for cropped copies.
3. Every candidate is confirmed by fitting the logo strength: the fit must remove most of the logo's
   outline energy. Plain image content never passes that test, which keeps false alarms away.
4. For video, a handful of frames are averaged first: moving content washes out, the static mark stays.

On the 29 real Gemini samples from the reference project the engine finds 27, finds 16 of 18 resized,
re-compressed or cropped variants, and raises no false alarm on 29 logo-free crops.

## Build

Requires JDK 17 and the Android SDK (API 35).

```bash
./gradlew :core:test          # engine tests (no Android SDK needed)
./gradlew :app:assembleDebug  # APK in app/build/outputs/apk/debug/
```

CI builds the debug APK on every push and uploads it as the `unblend-debug-apk` artifact.

## Setup for Firebase, AdMob and RevenueCat

The app builds and runs without any of these keys. Without them, Firebase does nothing, AdMob
shows Google's test ads, and Pro cannot be bought (debug builds can turn Pro on to test the flow).

1. **Firebase.** Create an Android app with the ID `com.manjulkadyan.unblend` in the Firebase
   console. Put the downloaded `google-services.json` in `app/`. The Google Services and
   Crashlytics Gradle plugins apply only when that file exists. Do not commit the file.
2. **Remote Config.** You can set these keys in the Firebase console. The app has a default for each:

   | Key | Default | Effect |
   | --- | --- | --- |
   | `free_saves_per_day` | 3 | Free saves each day |
   | `ads_enabled` | true | Turns all ads on or off |
   | `banner_enabled` | true | Banner on the home screen |
   | `interstitial_enabled` | true | Full-screen ad after a batch save |
   | `interstitial_min_interval_seconds` | 180 | Minimum time between two interstitials |
   | `app_open_enabled` | true | Ad when the app comes back to the foreground |
   | `rewarded_enabled` | true | "Watch an ad" button for one extra save |
   | `paywall_enabled` | true | Pro plans in the free-saves sheet and in Settings |

3. **AdMob.** Create the app and four ad units (banner, interstitial, rewarded, app open) in
   AdMob. Add the IDs to `local.properties`:

   ```properties
   admob.appId=ca-app-pub-XXXXXXXXXXXXXXXX~XXXXXXXXXX
   admob.banner=ca-app-pub-XXXXXXXXXXXXXXXX/XXXXXXXXXX
   admob.interstitial=ca-app-pub-XXXXXXXXXXXXXXXX/XXXXXXXXXX
   admob.rewarded=ca-app-pub-XXXXXXXXXXXXXXXX/XXXXXXXXXX
   admob.appOpen=ca-app-pub-XXXXXXXXXXXXXXXX/XXXXXXXXXX
   ```

   Also set up the GDPR consent message under Privacy and messaging in AdMob. The app shows it
   through Google's User Messaging Platform, and Settings gets a "Privacy options" row where the
   law requires one.
4. **Google Play Console.** Create the Pro products: a monthly and a yearly subscription, and a
   one-time lifetime product if you want one.
5. **RevenueCat.** Connect the Play app, import the products, and create an entitlement with the
   ID `pro`. Attach every Pro product to it. Make a current offering with the Monthly, Annual and
   Lifetime packages. Put the Google public API key in `local.properties`:

   ```properties
   revenuecat.apiKey=goog_XXXXXXXXXXXXXXXXXXXXXXXX
   ```

CI can pass the same values as environment variables, for example `ADMOB_APPID` and
`REVENUECAT_APIKEY`.

To benchmark the engine on your own images:

```bash
UNBLEND_SAMPLES=/path/to/images UNBLEND_OUT=/tmp/out ./gradlew :core:test --tests '*SampleBenchmark*' --rerun
```

## Not in this version

- Play Billing and AdMob. The Pro and "watch an ad" buttons are in place; release builds say they are
  not set up yet, debug builds simulate them so the flow can be tried. Free saves: 3 a day. Pro plans:
  $1 a month, $7 a year or $15 lifetime.
- Templates for other AI tools' visible marks.
- Brushing on video, and an on-device ML inpainting model for large brushed areas.

## Credits

The logo alpha maps come from the MIT-licensed
[GargantuaX/gemini-watermark-remover](https://github.com/GargantuaX/gemini-watermark-remover).
IBM Plex fonts are under the SIL Open Font License. See `NOTICE`.
