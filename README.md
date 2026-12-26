# Unblend

An Android app that takes the visible AI mark off images and videos. The cleaning runs on the
phone, and no image or video is uploaded.

## What it does

- **Exact removal.** Finds the visible Gemini mark and reverses the blend, so the original pixels come
  back rather than a blurry patch. The app says plainly whether a mark was removed exactly or partly
  filled by estimate, and can show which pixels were estimated.
- **Works on edited copies.** Besides the fixed layouts of untouched downloads, it searches resized
  copies (any scale) and cropped copies, which is where most one-tap removers fail.
- **Video.** Finds the static mark across frames of a Gemini/Veo clip and reverses the blend on every
  frame on the GPU (Media3 Transformer). Sound is kept. Copies go to `Movies/Unblend`.
- **Mark by hand.** Draw a box or brush over anything the auto pass missed, on images and videos, with an
  eraser and undo. On an image, an AI model on the phone redraws what was behind it, or nearby colours fill it
  when the model cannot run. On a video, the area is filled from its surroundings in every frame.
- **Tap to erase.** Tap an object in a photo to select it, tap more to add them, and erase them together.
  "Change area" switches between a part and the whole object. The models run on the phone.
- **Follow a moving mark.** Mark it on any one frame and turn on "The mark moves". Unblend finds it in the
  other frames, whether it jumps or glides, and fills it there. A strip shows where it was found.
- **Play before saving.** A cleaned video plays in the editor, with sound, before it is saved.
- **Text.** Finds the lines of text in a photo (Latin, Devanagari, Korean, Japanese and Chinese letters)
  and removes the ones you leave selected, with the same fill as marking by hand.
- **Face blur.** Finds the faces in an image and blurs the ones you leave selected. Draw an oval over a
  face it missed. The detection model downloads on first use and works offline after that. Images only.
- **Hidden data.** Shows the location, camera, date and author stored inside a photo, and saves a copy
  without them. Android blanks the location in picked photos, so the app says when one was hidden and,
  on phones whose picker supports it, lets people choose the photo again with its location.
- **Batch and share sheet.** Pick up to 20 images or videos, or share them to Unblend from any app.
  Review each, then save copies to `Pictures/Unblend`. Originals are never changed.
- **Private.** Images and videos are cleaned on the phone and never uploaded. No account, Photo
  Picker only (no storage permission). The app uses the network only for ads, Pro purchases, AI model
  downloads, usage analytics and crash reports.
- **Free and Pro.** Free users get a daily number of saves, can watch a rewarded ad for one more
  save, and see ads. Unblend Pro (RevenueCat) removes the daily limit and all ads.

Only the visible mark is targeted. The app does not try to remove invisible SynthID watermarks, and it
tells people the image is still AI-made before their first save. A saved image is encoded again as a new
file, so it does not keep the original's metadata: C2PA Content Credentials, EXIF (location, camera,
date) and the rest.

## Screens

Built from the Unblend design system (neutral grey chrome, rubylith red for the mark, blue for restored
pixels, IBM Plex Sans): home, queue, editor (mark found, no mark, brush, compare, show changes), save
sheet, batch progress, results, saved and failed snackbars, settings and the free-saves sheet. Light and
dark themes follow the system or the setting.

## Project layout

| Module | What it holds |
| --- | --- |
| `core` | Pure Kotlin engine (`WatermarkEraser`, `WatermarkDetector`, `AlphaUnblender`, `ModelFiller`, `Inpainter`, `FaceBlur`, `MarkedArea`, `EdgeFill`, `MarkTracker`). No Android dependencies, unit tested on the JVM. |
| `app` | Jetpack Compose UI, video removal (`UnblendEffect`, `MarkedAreaEffect`, `VideoRemover`, `MarkFollower`), saving and settings. |

### How detection works

1. Try the known logo layouts (size and margin) of untouched downloads and of Veo video frames,
   allowing a couple of pixels of drift.
2. If none fits well, search uniformly resized layouts at every logo size, then scan the native sizes
   near the corner for cropped copies.
3. Every candidate is confirmed by fitting the logo strength: the fit must remove most of the logo's
   outline energy. Plain image content never passes that test, which keeps false alarms away.
4. For video, a handful of frames are averaged first: moving content washes out, the static mark stays.

### How following works

1. The outline of the marked thing is compared by edge direction, near its last place first and over the
   whole frame when that match is poor.
2. The scene behind it is taken out of the outline, using the moment the mark leaves or reaches the marked
   place, or the median of all matched places. The video is then searched again with the clean outline.
3. The area to fill is cut down to the mark's own strokes, and moved to its place in every frame.

The mark has to keep its size and shape. Very faint marks over heavily compressed video can be lost.

On the 29 real Gemini samples from the reference project the engine finds 27, finds 16 of 18 resized,
re-compressed or cropped variants, and raises no false alarm on 29 logo-free crops.

### How the AI fill works

The model is [LaMa](https://github.com/advimman/lama) (big-lama, Apache 2.0). It is not part of the app: the
first fill offers a one-time download of 104 MB. `ModelStore` resumes a stopped download, checks its
SHA-256 and keeps it out of backups. It comes from Hugging Face. The Remote Config key `model_mirror`
can hold the `https` address of a folder with the same file names, which is then tried first.

The model runs with the LiteRT copy in Google Play services, on the GPU where possible, then on the
processor. It works on a 512 px square, so `ModelFiller` splits the mask into separate areas and fills
each in a crop. Thin areas keep full resolution, thick ones are scaled down so the model still sees
enough around them. The colours are then matched at the edge of the mask, and nothing outside it changes.
Without the download, or on a phone that cannot run it, the area is filled from nearby colours.

A tool that selects something to erase calls `MainViewModel.fillMask` with its mask. A tool with a model of
its own adds it to `AiModel` and calls `MainViewModel.withModel`.

### How tap to erase works

The first tap offers a one-time download of 103 MB, on top of the AI fill's. SAM 2.1 (Hiera-Tiny) reads the
photo once, then gives three possible areas for each tap. `AreaPicker` puts the one closest to a second
model's answer first (Google's MagicTouch), because SAM often prefers a part to the whole. The chosen area
gets a slightly wider edge and goes to `fillMask`.

### How text removal works

`TextFinder` runs Google's ML Kit text recognition on the phone, once per script, and `TextBoxes` joins
the lines they report. The models belong to Google Play services, which fetches them when the app is
installed from Play, so they are not in the APK. If they are missing the Text tool asks for them, and a
phone without Google Play services cannot use the tool. `TextMask` follows the shape of the letters
where they have a clear colour of their own and covers the whole line where they do not.

## Build

Requires JDK 17 and the Android SDK (API 36). The app targets API 36 (`compileSdk` and
`targetSdk` are 36). The minimum is API 29.

```bash
./gradlew :core:test          # engine tests (no Android SDK needed)
./gradlew :app:assembleDebug  # APK in app/build/outputs/apk/debug/
```

CI builds the debug APK on every push and uploads it as the `unblend-debug-apk` artifact. It also builds
the release APK, unsigned, to catch problems that only a shrunk build has.

### Release build

```bash
./gradlew :app:bundleRelease  # AAB in app/build/outputs/bundle/release/
```

The build is signed when `local.properties` holds the upload key. Never commit the key or its passwords:

```properties
release.storeFile=unblend-upload.jks
release.storePassword=...
release.keyAlias=upload
release.keyPassword=...
```

The build needs a connection, because it sends the Crashlytics mapping file to Firebase. It prints a warning
when the upload key, `app/google-services.json`, an AdMob ID or the RevenueCat key is missing. An AdMob ID
that is one of Google's test IDs (`ca-app-pub-3940256099942544...`) counts as missing, because a release
with test ads earns nothing. Raise `versionCode` in `app/build.gradle.kts` for every upload.
[RELEASE.md](RELEASE.md) lists what to do and test first.

Every key in `local.properties` can also come from an environment variable. The name is the key
in capitals, with `_` in place of `.`. For example, `admob.appId` becomes `ADMOB_APPID`, and
`release.storeFile` becomes `RELEASE_STOREFILE`.

## Setup for Firebase, AdMob and RevenueCat

Firebase is set up in the repository. The app builds and runs without the other keys: AdMob then shows
Google's test ads, and Pro cannot be bought (debug builds can turn Pro on to test the flow).

1. **Firebase.** `app/google-services.json` is in the repository. Its API key ships inside every APK, so
   it is not a secret, but restrict it in the Google Cloud console to the Android app
   `com.manjulkadyan.unblend` and its signing certificates. To use another Firebase project, replace
   the file. Without it the app still builds, and Analytics, Remote Config and Crashlytics do nothing.
2. **Remote Config.** You can set these keys in the Firebase console. The app has a default for each:

   | Key | Default | Effect |
   | --- | --- | --- |
   | `free_saves_per_day` | 3 | Free saves each day |
   | `ads_enabled` | true | Turns all ads on or off |
   | `banner_enabled` | true | Banner on the home screen |
   | `interstitial_enabled` | true | Full-screen ad after a batch save |
   | `interstitial_min_interval_seconds` | 180 | Minimum time between two interstitials |
   | `app_open_enabled` | true | Ad when the app comes back to the foreground |
   | `rewarded_enabled` | true | "Watch 1 ad" button in the free-saves sheet |
   | `rewarded_saves_per_ad` | 5 | Waiting saves that one rewarded ad unlocks. One ad unlocks the smaller of this value and the number of waiting files |
   | `paywall_enabled` | true | Pro plans in the free-saves sheet and in Settings |
   | `quota_chip_enabled` | true | "N free saves left today" chip next to the save buttons. A tap opens the Pro sheet |
   | `upsell_last_free_save` | true | Snackbar with a Pro offer after the last free save of the day |
   | `upsell_after_batch` | true | Snackbar with a Pro offer after a batch save of 3 or more files |
   | `paywall_default_plan` | yearly | Plan selected first in the Pro sheet: `monthly`, `yearly` or `lifetime` |
   | `lifetime_enabled` | true | Shows the lifetime plan in the Pro sheet |
   | `model_mirror` | empty | Folder address to try first for AI model downloads |

   The upsells and the chip also need `paywall_enabled`. Each upsell shows at most once each
   time the app runs.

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
   law requires one, for Pro users too.
   Firebase Analytics follows the same answer: it stays off until the consent check says it may
   run. Without a consent message in AdMob the check can fail, and Analytics then stays off.
4. **Google Play Console.** Create the Pro products: a monthly and a yearly subscription, and a
   one-time lifetime product if you want one. The app shows the prices that Google Play
   reports, and "Loading prices…" until they load.
5. **RevenueCat.** Connect the Play app, import the products, and create an entitlement with the
   ID `pro`. Attach every Pro product to it. Make a current offering with the Monthly, Annual and
   Lifetime packages. Put the Google public API key in `local.properties`:

   ```properties
   revenuecat.apiKey=goog_XXXXXXXXXXXXXXXXXXXXXXXX
   ```

### Analytics events

The app sends these events to Firebase Analytics. Events carry counts, kinds and reasons only.
They never carry a file name, a path or image content. Debug builds also write each event to
logcat with the tag `UnblendTelemetry`.

| Event | Parameters | When |
| --- | --- | --- |
| `image_opened`, `video_opened` | `count` | Files were added |
| `mark_found`, `no_mark` | `kind`, `exact` | The scan of a file ended |
| `save_completed` | `count`, `videos`, `pro` | A save ended |
| `share_completed`, `copy_completed` | `kind` | A share or a copy ended |
| `batch_completed` | counts | A batch removal ended |
| `save_failed`, `share_failed`, `copy_failed`, `paste_failed` | `reason` | The action failed |
| `brush_used` | `strokes`, `kind` | The area marked by hand was filled |
| `object_tapped` | `found` | A tap looked for an object in a photo |
| `objects_erased` | `count` | The tapped objects were filled |
| `preview_played` | none | A cleaned video was played in the editor |
| `mark_followed` | `found`, `places` | Looking for a moving mark ended. `found` is the percent of frames, 0 when it failed |
| `model_download` | `model`, `result` | An AI model download ended. `result` is `done`, `failed` or `no_space` |
| `text_searched` | `count` | The Text tool looked at a photo. `count` is lines found |
| `text_removed` | `count`, `found` | Text was removed. `count` is lines selected |
| `area_filled` | `tool`, `engine` | A fill ended. `engine` is `gpu`, `cpu` or `spread` (nearby colours) |
| `faces_blurred` | `count`, `drawn` | Faces were blurred. `drawn` counts the ovals drawn by hand |
| `compare_opened`, `show_changes_opened`, `undo` | none | Editor actions |
| `free_limit_shown` | `count` | The free-saves sheet opened |
| `paywall_shown` | `source` | Pro plans showed, in the Pro sheet or in the free-saves sheet |
| `paywall_dismissed` | `source`, `plan_selected` | Pro plans closed without a purchase |
| `plan_selected` | `plan`, `source` | A plan was tapped |
| `purchase_started`, `purchase_completed`, `purchase_cancelled` | `plan`, `source`, `price`, `currency` | Purchase flow |
| `purchase_pending` | same | Google Play still waits for the payment |
| `purchase_failed` | same, plus `reason` | The purchase failed |
| `purchase_not_ready` | `plan`, `source` | RevenueCat is not set up |
| `restore_completed` | `found` | A restore ended |
| `restore_failed` | none | Google Play could not be reached for a restore |
| `upsell_shown` | `source` | An upsell snackbar showed |
| `rewarded_offered` | `pending`, `granted` | The free-saves sheet offered a rewarded ad |
| `rewarded_not_ready` | `pending` | No rewarded ad was loaded |
| `rewarded_earned` | `granted` | The rewarded ad was watched to the end |
| `ad_shown` | `format` | A full-screen ad showed |
| `ad_load_failed`, `ad_show_failed` | `format`, `code` | AdMob error |
| `banner_impression` | none | The banner recorded an impression |
| `ad_impression` | `ad_platform`, `ad_format`, `ad_unit_name`, `value`, `currency` | AdMob paid event, for ad revenue |

Values of `source`: `settings`, `save_limit`, `share_limit`, `copy_limit`, `quota_chip`,
`upsell_last_free`, `upsell_batch`.

User properties: `pro`, `plan`, `free_saves_left_bucket` (`0`, `1-2`, `3+`) and
`install_days_bucket` (`0`, `1-6`, `7-29`, `30+`). Crashlytics reports carry the keys `pro` and
`screen`. When Firebase and RevenueCat both run, the app sends the Analytics app instance ID to
RevenueCat.

To benchmark the engine on your own images:

```bash
UNBLEND_SAMPLES=/path/to/images UNBLEND_OUT=/tmp/out ./gradlew :core:test --tests '*SampleBenchmark*' --rerun
```

### Face detection and the Play data safety form

Faces are found by Google's ML Kit (`play-services-mlkit-face-detection`) on the phone, so no image
leaves it. Google Play services downloads the model on first use. Without Play services or a connection
the search fails, and ovals can still be drawn by hand. ML Kit does send Google usage and diagnostic
data, such as the device model, the app version and how long a call took. Google lists what to declare in
[ML Kit's data disclosure](https://developers.google.com/ml-kit/android-data-disclosure).

## Not in this version

- Templates for other AI tools' visible marks.
- Face blur on video.

## Credits

The logo alpha maps come from the MIT-licensed
[GargantuaX/gemini-watermark-remover](https://github.com/GargantuaX/gemini-watermark-remover).
IBM Plex fonts are under the SIL Open Font License. See `NOTICE`.
