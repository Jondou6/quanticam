# Google Play: QuantiCam 0.2 for Android

Package `com.quantisheet.quanticam`, version 0.2 (code 2). Check every answer against Play Console's current wording when filling it in.

## Signed App Bundle

`.github/workflows/android-release.yml` makes `QuantiCam-0.2.aab`. It needs QuantiCam's own upload key in four repository secrets:
`ANDROID_KEYSTORE_B64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`. The top of that file says how to
make the key. Keep the keystore and its passwords somewhere safe outside GitHub, and turn on Play App Signing so that a lost
upload key can be replaced. The workflow never uploads to Google Play.

## Data safety

- **Does the app collect or share any of the required user data types?** Yes.
- **Is all of the user data encrypted in transit?** Yes. Uploads and sign-in only use https.
- **Do you provide a way to request that data is deleted?** People delete their photos in their own QuantiLink or Dropbox folder.
  Only answer yes if that meets Google's wording for QuantiLink accounts.
- **Photos and videos, Photos:** collected, because photos sent to QuantiLink reach a service we run, whether auto-upload sends them or
  the person picks them by hand. Optional (nothing is sent until the person connects an account). Purpose: App functionality. Not processed only in passing: QuantiLink keeps them.
- **Personal info, Email address:** collected, optional, App functionality. QuantiCam reads the connected QuantiLink account's email to
  show which account is connected. The Dropbox account's email is shown on the phone and never reaches us.
- **Location:** the stamp is worked out on the phone. If the location stamp is on, the place is part of an uploaded photo, so
  **Precise location** is collected too for photos sent to QuantiLink: optional, App functionality.
- **Shared with other companies:** photos go to Dropbox only when the person connects their own Dropbox. Google doesn't
  count a transfer the person starts and expects as sharing.
- **Videos, sound, device ids, analytics, ads:** none leave the phone.

## Permissions

`INTERNET` and `ACCESS_NETWORK_STATE` are declared for uploads. Picking earlier photos adds no permission: the app lists only photos it
saved itself, which Android 10 and later always allow. It doesn't ask for `READ_MEDIA_IMAGES`, so Play's photo and video permissions
declaration isn't needed.

## Before it goes to review

- Publish `store/privacy.html` as the privacy policy. It covers auto-upload.
- Dropbox's production approval (below), so that more than 500 people can connect.
- QuantiLink's server must answer at consensusportal.com. Until it does, the QuantiLink choice in Settings can't connect, and a
  reviewer who tries it will see that.
- App access: give the reviewer a test account for auto-upload, or say that the camera works fully without one.

## Dropbox production approval

App **QuantiCam**, app key `zl0kmjc0snr1rhf` (public), scoped access, Full Dropbox, status Development, up to 500 users. Permissions
and what they are for:

- `account_info.read`: show which account is connected and find a team's root folder
- `files.metadata.read`: list folders so the person can pick one
- `files.content.write`: add photos and make a new folder

Apply under Settings, Status, Apply for production. It asks for a description, the app's name, icon and website, and links to try
the app and to the privacy policy. Suggested description: "QuantiCam is a camera for Android, iPhone and iPad that stamps the date, time
and place on photos. If the person connects Dropbox, photos are added to a folder they pick, as they are taken or when they choose them,
with a folder for each job if they like. QuantiCam doesn't
read, change or delete any files in Dropbox."
