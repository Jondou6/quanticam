# QuantiCam

A camera for iPhone, iPad and Android that puts the date and time on photos and videos. Part of the Quanti suite.

- **Photo and Video** modes, front and back cameras, flash and light, pinch to zoom, tap to focus, grid.
- **Date and time stamp**, on or off from the camera screen, burned into the saved pixels of photos and every video frame.
  Choose the date format (5), 12 or 24-hour clock, seconds, day of the week, a note line (job, site or name),
  six positions, three looks (Film amber, Clean white, Plate) and three sizes. The viewfinder shows the stamp exactly as it will be saved.
- **Microphone on** by default for videos (can be turned off). Video quality 720p, 1080p or 4K.
- **Auto-upload** (off by default): every photo also goes to a Dropbox or QuantiLink folder the person picks, in the background,
  named with the date and time it was taken. Wi-Fi only if they like. Videos aren't uploaded.
- **By hand:** signed in, the last photo or any earlier ones can be sent too, whether auto-upload is on or off.
- **A folder for each note** (Dropbox): photos go in `QuantiCam/<note>`, until the person picks another folder or turns it off.
- No ads or tracking, and no account needed for the camera. Photos and videos go to the phone's gallery or Photos library.

## What is where

- `android/`: Kotlin, Jetpack Compose and CameraX. Android 8.1 (API 27) or later. Videos are stamped on the GPU with
  CameraX's `OverlayEffect`; photos are stamped at full resolution by the same `StampPainter`.
- `ios/`: SwiftUI and AVFoundation, iOS 17 or later. Videos are written frame by frame with `AVAssetWriter` and the stamp
  is composited with Core Image; files are QuickTime movies written in one-second fragments, so a cut-off recording still plays.
  A recording that is cut off (the app goes to the background, a call comes in, the camera fails, or the app is closed)
  is still saved to Photos when it has usable video, and the app says so. If the app was killed mid-recording, the next
  launch saves what reached the disk. A recording Photos refuses (adding to Photos is off) is never deleted: it is kept
  and saved at the next launch.
  The Xcode project is generated from `ios/project.yml` with XcodeGen.

## Auto-upload

Photos are saved to the gallery first, then queued on disk and sent by WorkManager (Android) or a background `URLSession`
(iOS), so uploads survive a lost connection, the app closing and a restart. The folder is fixed when a photo is taken or picked.
Photos sent by hand use the same queue. Neither app asks to read the photo library: Android lists only photos QuantiCam saved itself
(ones from before a reinstall don't show), and iOS uses Apple's photo picker, which hands over only what is picked.
The lasting sign-in is kept in the iOS Keychain, or encrypted with a key from the Android Keystore.

**QuantiLink** is connected with an access key the person makes in QuantiLink on the web (their name, Account settings,
Desktop sync). It uses QuantiLink's integration API and works with folder ids, so renaming a folder doesn't break uploads. The
address can be changed for a self-hosted QuantiLink and must be https. The key gives QuantiCam everything that person can do
in QuantiLink, so it should be made for QuantiCam alone, and it can be disconnected there at any time.

**Dropbox** sign-in is on Dropbox's own page (OAuth with PKCE). It uses the "QuantiCam" app registered at dropbox.com/developers/apps: scoped access, Full Dropbox; permissions
`account_info.read`, `files.metadata.read` and `files.content.write`; public clients allowed; redirect URI `db-<app key>://oauth`.
The app key is public (there is no secret in the app) and is set in `android/gradle.properties` (`quanticam.dropboxKey`) and
`ios/QuantiCam/Upload/AutoUpload.swift` (`appKey`). With an empty key Dropbox is left out of the app.

The Dropbox app is in Development status with additional users enabled, so up to 500 Dropbox accounts can sign in, which
covers staff testing. **Apply for production before a public release.**

The tests use stand-ins for both: a small server on the emulator, and a `URLProtocol` on the simulator (`-demo-upload`).
Neither proves a real account works; check that by hand on a phone before a release. To run the Android client against a
real QuantiLink, set `QUANTILINK_TEST_URL` and `QUANTILINK_TEST_KEY` before `./gradlew testDebugUnitTest`; use a test account. Before that
release, publish the auto-upload wording in `store/privacy.html` and use the matching parts of `store/app-store.md`.

## Building

GitHub Actions does it (`.github/workflows/build.yml`) on every push: unit tests on both, then a tour of the app on an
Android 8.1 and an Android 14 emulator (taking real stamped photos and videos with the emulator's camera and checking the
stamp is in the saved pixels), and on an iPhone and an iPad simulator. The debug APK, pictures of each screen, the photos,
video frames and videos are under the run's Artifacts.

On a computer: `cd android && ./gradlew assembleDebug`, or `cd ios && xcodegen generate && open QuantiCam.xcodeproj`.

### Android release signing

A release build (`assembleRelease`, `bundleRelease`) needs `QC_KEYSTORE` (path to the keystore file),
`QC_KEYSTORE_PASSWORD`, `QC_KEY_ALIAS` and `QC_KEY_PASSWORD`. Without them it stops with an error that names what is
missing; it never falls back to the debug key on its own. For a local test build only,
`./gradlew assembleRelease -PallowDebugSignedRelease=true` signs with the debug key and adds `-DEBUG-SIGNED` to the version
name. Don't publish that APK. `android/ci/check-release-signing.sh` tests all of this and runs in CI.

### Testing on real phones

Jon tested QuantiCam on his iPhone on December 20, 2026 and it worked. Saving a cut-off recording hasn't been checked on a
real phone yet (only by the unit tests on the simulator), and neither has the Android app.

## TestFlight

`.github/workflows/ios-testflight.yml` archives the iPhone/iPad app, signs it and uploads it to TestFlight. It needs:

1. The QuantiCam app record in App Store Connect (bundle ID `com.quantisheet.quanticam`, already registered).
2. Four repository secrets, the same values the Quanticast repo uses: `APPLE_TEAM_ID`, `ASC_KEY_ID`, `ASC_ISSUER_ID`,
   `ASC_KEY_P8`.

Run it from the Actions tab ("QuantiCam to TestFlight"), by pushing an `ios-v*` tag, or by changing `.github/run/ios`
on a `claude/` branch.
