# QuantiCam on the App Store

Everything App Store Connect asks for, ready to paste. Pictures are in `store/screenshots/` (made by CI).

| Field | Value |
|---|---|
| Name (30 max) | QuantiCam: Timestamp Camera |
| Subtitle (30 max) | Date, time and place on photos |
| Bundle ID | com.quantisheet.quanticam |
| SKU | quanticam-ios |
| Primary category | Photo & Video |
| Secondary category | Productivity |
| Price | Free (assumed, change if not) |
| Age rating | 4+ (no objectionable content in any questionnaire answer) |
| Copyright | 2026 Quanti Suite |
| Support URL | https://quantisuite.com/ |
| Marketing URL | https://quantisuite.com/ |
| Privacy Policy URL | https://quantisheet.com/quanticam/privacy (publish `store/privacy.html` there first) |
| Encryption | Uses no non-exempt encryption (`ITSAppUsesNonExemptEncryption` = NO is in the app) |
| Sign-in needed for review | No |

## Promotional text (170 max)

Stamp the date, time and place right into your photos and videos. Proof of when and where, in a camera that feels as good as it looks.

## Keywords (100 max)

timestamp,date stamp,time stamp,gps,location,proof,photo,video,watermark,site,job,inspection,camera

## Description

QuantiCam is a camera that stamps the date and time on every photo and video, so you always have proof of when, and if you like, where it was taken.

The stamp is burned into the picture as you take it, not added later, and it looks right: a warm film-style date, a clean white line, or a dark plate that reads on any background.

STAMP IT YOUR WAY
• Date, time, seconds and day of the week, each on or off
• 12 or 24-hour clock
• Five date formats: Dec 20, 2026 · 12/20/2026 · 20/12/2026 · 2026-12-20 · December 20, 2026
• Put it in any corner or along the top or bottom
• Film, Clean or Plate look, in three sizes
• Add a note above the date, such as a job, site or name

WHERE IT HAPPENED
• Turn on the location stamp to add the street address, GPS coordinates or both

VIDEO TOO
• The stamp ticks along live in your videos, second by second
• Sound recorded with the microphone, which you can turn off
• 720p, 1080p or 4K
• Recordings cut short by a call or a dead battery are saved, not lost

BUILT FOR WORK
• Contractors, inspectors, property managers, insurance claims, deliveries, field service and anyone who needs to show when a photo was taken
• Front and back cameras, flash and a grid

PRIVATE BY DESIGN
• No account, no ads, no tracking
• Photos and videos go straight to your Photos library. QuantiCam only asks to add, never to read your library.

QuantiCam is part of the Quanti suite, with QuantiSheet, QuantiClip and QuantiLink.

## What's New (version 1.0)

The first release of QuantiCam.

## App Privacy (the "nutrition label")

Choose **Data Not Collected**. QuantiCam has no servers, analytics, ads or accounts. The address lookup for the location stamp is done by Apple's own geocoder on the device's behalf, which Apple's rules don't count as the developer collecting data.

## App Review notes

QuantiCam needs no sign-in. Allow the camera and microphone when asked. To see the location stamp, open Settings (gear, top right), turn on "Stamp the location" and allow location. The stamp is drawn into the saved photo or video, which is added to Photos.

---

# Version 1.1: auto-upload

Use these only when submitting a build that has auto-upload in it. Everything above is for 1.0, which has none.

**What's New:** Send your photos to Dropbox or QuantiLink. Every photo can go by itself as you take it, or pick the ones you want. Add a note such as a job or site, and its photos get their own Dropbox folder. Connect in Settings under Auto-upload.

**Add to the description, after BUILT FOR WORK:**

STRAIGHT TO YOUR FOLDER
• Turn on auto-upload and every photo also goes to a Dropbox or QuantiLink folder you pick, named with the date and time
• Or send the last photo, or any earlier ones, yourself
• Give each job its own Dropbox folder, named after the note on your photos
• Carries on in the background, and waits when there's no signal
• Wi-Fi only if you like

**Change in PRIVATE BY DESIGN:** "No account, no ads, no tracking" becomes "No QuantiCam account, no ads, no tracking", and "Photos and videos go straight to your Photos library" gains "and, only if you connect one, photos to your Dropbox or QuantiLink folder".

**App Privacy:** 1.0's "Data Not Collected" no longer fits. Photos sent to Dropbox never reach us, but we run QuantiLink, so photos sent there are data we collect. Expected answers: Photos or Videos, used for App Functionality, linked to the person, not used for tracking. The person's QuantiLink email is read to show which account is connected. With the location stamp on, a photo sent to QuantiLink also shows the place, so consider Precise Location too, as `google-play.md` does. Check each answer against Apple's current wording when submitting.

**Export compliance:** nothing to answer. `ITSAppUsesNonExemptEncryption` is NO in the app, which only uses iOS's own HTTPS.

**App Review notes, add:** Uploading is optional and off. Picking earlier photos uses Apple's photo picker (PHPicker), so the app asks for no permission to read the library. To test it, go to Settings, Auto-upload and sign in with any Dropbox account, or connect QuantiLink with the test key in these notes. (Make a QuantiLink test account and key for the reviewer, and remove it after the review.)

**Google Play:** see `google-play.md`.
