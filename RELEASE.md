# Release checklist

Use a real phone and a build from Play's internal testing track. Add the phone as a test device in AdMob, and
never tap live ads.

## Set up

- [ ] Back up the upload key (`.jks`) and its passwords from `local.properties` outside this computer
- [ ] AdMob: create the app and four ad units, and put the five IDs in `local.properties`
- [ ] AdMob: publish the GDPR consent message under Privacy and messaging
- [ ] Play Console: create the app, turn on Play App Signing and set up the monthly, yearly and lifetime products
- [ ] RevenueCat: connect Play, attach the products to the `pro` entitlement, make a current offering, and put
      the Google public key in `local.properties`
- [ ] Google Cloud: restrict the Firebase API key to the app, with the SHA-1 of both the upload key and the
      Play app signing key
- [ ] Raise `versionCode` (not for the first upload)
- [ ] `./gradlew :core:test :app:lintDebug :app:bundleRelease` passes and prints no "Not ready for Google Play"
      warning

## Play Console

- [ ] All four links in Settings > About open
- [ ] Data safety covers ads, analytics, crash reports, purchases and ML Kit
- [ ] Declare ads, the advertising ID and the foreground service types
- [ ] Store text, screenshots, content rating and privacy policy link

## Test: main features

- [ ] Remove the mark from an original Gemini image, then a resized, a cropped and a screenshot copy
- [ ] A normal photo shows "No known mark found"
- [ ] Compare, show changes and undo
- [ ] Save, share, copy and paste. The original stays unchanged
- [ ] Open images from the picker, share menu, gallery Edit, Open with, widget and quick settings tile
- [ ] Process 20 files, leave the app midway, and see the progress and finished notifications

## Test: editing tools

- [ ] Mark by hand, with eraser and undo
- [ ] AI fill and tap to erase: turn off the internet during each download, then resume
- [ ] Text removal in English, Hindi and Korean
- [ ] Face blur, including an oval drawn by hand
- [ ] Hidden data: save without it, then check the location is gone

## Test: video

- [ ] Remove a Veo mark, then check sound, length and rotation
- [ ] Follow a moving mark, and play before saving
- [ ] A long 1080p video, and cancelling one midway

## Test: ads, free saves and privacy

- [ ] The 4th save in a day shows the limit, and it resets the next day
- [ ] A rewarded ad unlocks the waiting saves. Closing it early does not
- [ ] A full-screen ad shows after a batch, at most once every 3 minutes
- [ ] An ad shows after 30 seconds away, never over the lock screen or after the photo picker
- [ ] The EU consent form works for both accept and refuse
- [ ] As a Pro user in the EU, refuse in Privacy options. The choice is kept after a restart

## Test: Pro, with a Play license tester

- [ ] Buy monthly, yearly and lifetime. Prices show in the local currency
- [ ] Cancel a purchase, use a declined card, and use a slow (pending) payment
- [ ] Ads go away right after buying, and Pro works offline
- [ ] Reinstall, then get the purchase back with "Restore purchase"
- [ ] Let a test subscription expire and reopen the app. Ads and the daily limit return

## Test: phones and conditions

- [ ] Android 10, a recent version and a phone with little memory
- [ ] First launch offline, nearly full storage, and notifications refused
- [ ] Dark mode, large text, Hindi, Korean and Vietnamese
- [ ] A test crash shows readable names in Crashlytics
