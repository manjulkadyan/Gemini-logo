# Unmark

An Android app that removes the visible sparkle logo from AI-generated images, fully offline.

## What it does

- **Automatic removal.** Finds the logo and undoes it exactly with reverse alpha blending, so the
  original pixels come back rather than a blurry patch.
- **Works on edited copies.** Besides the fixed layouts of untouched downloads, it searches resized
  copies (any scale) and cropped copies, which is where most one-tap removers fail.
- **Brush.** Paint over anything the auto pass missed and it is filled from the surroundings.
- **Batch and share sheet.** Pick up to 30 images, or share them to Unmark from any app. Save one or
  all to `Pictures/Unmark` at full resolution (JPEG stays JPEG, everything else is PNG).
- **Private.** No internet permission, no account, Photo Picker only (no storage permission).

Only the visible logo is touched. Invisible SynthID watermarks and C2PA Content Credentials are left
in place on purpose, and the app reminds users that the image is still AI-generated.

## Project layout

| Module | What it holds |
| --- | --- |
| `core` | Pure Kotlin engine (`WatermarkEraser`, `WatermarkDetector`, `AlphaUnblender`, `Inpainter`). No Android dependencies, unit tested on the JVM. |
| `app` | Jetpack Compose UI: picker, share-sheet intake, before/after compare slider, brush, undo, batch save. |

### How detection works

1. Try the known logo layouts (size and margin) of untouched downloads, allowing a couple of pixels of drift.
2. If none fits well, search uniformly resized layouts at every logo size, then scan the native sizes
   near the corner for cropped copies.
3. Every candidate is confirmed by fitting the logo strength: the fit must remove most of the logo's
   outline energy. Plain image content never passes that test, which keeps false alarms away.

On the 29 real Gemini samples from the reference project the engine finds 27, finds 16 of 18 resized,
re-compressed or cropped variants, and raises no false alarm on 29 logo-free crops.

## Build

Requires JDK 17 and the Android SDK (API 35).

```bash
./gradlew :core:test          # engine tests (no Android SDK needed)
./gradlew :app:assembleDebug  # APK in app/build/outputs/apk/debug/
```

CI builds the debug APK on every push and uploads it as the `unmark-debug-apk` artifact.

To benchmark the engine on your own images:

```bash
UNMARK_SAMPLES=/path/to/images UNMARK_OUT=/tmp/out ./gradlew :core:test --tests '*SampleBenchmark*' --rerun
```

## Not in this version

- Ads and the one-time Pro unlock (needs AdMob and Play Billing accounts).
- Templates for other AI tools' visible logos, and video.
- An on-device ML inpainting model for large brushed areas (the current fill is a fast diffusion fill,
  best on small areas).

## Credits

The logo alpha maps come from the MIT-licensed
[GargantuaX/gemini-watermark-remover](https://github.com/GargantuaX/gemini-watermark-remover). See `NOTICE`.
