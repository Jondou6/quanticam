# QuantiCam

A camera for iPhone, iPad and Android that puts the date and time on photos and videos. Part of the Quanti suite.

- **Photo and Video** modes, front and back cameras, flash and light, pinch to zoom, tap to focus, grid.
- **Date and time stamp**, on or off from the camera screen, burned into the saved pixels of photos and every video frame.
  Choose the date format (5), 12 or 24-hour clock, seconds, day of the week, a note line (job, site or name),
  six positions, three looks (Film amber, Clean white, Plate) and three sizes. The viewfinder shows the stamp exactly as it will be saved.
- **Microphone on** by default for videos (can be turned off). Video quality 720p, 1080p or 4K.
- No account, no ads, no internet access. Photos and videos go to the phone's gallery or Photos library.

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
