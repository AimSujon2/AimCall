# AimCall Google Play release checklist

## Current release configuration
- Application ID: `com.aimcall` (do not change after publishing).
- Version: `0.4.0`, version code `4`.
- Compile/target SDK: Android 16 / API 36.
- Minimum SDK: 26.
- Distribution format: signed Android App Bundle (`.aab`), not a sideload APK.
- Signing: a dedicated, stable upload keystore supplied through GitHub Actions secrets. Google Play App Signing should manage the app-signing key for the Play listing.

## One-time upload-key setup
Create a dedicated upload key on a trusted computer. Keep the JKS file and passwords in at least two secure offline locations. Never commit the keystore or passwords to Git.

```bash
keytool -genkeypair -v -keystore aimcall-upload.jks -keyalg RSA -keysize 2048 -validity 10000 -alias aimcall-upload
```

Create a base64 copy for GitHub Actions (do not paste the raw keystore or passwords into chat):

Linux:
```bash
base64 -w 0 aimcall-upload.jks
```

macOS:
```bash
base64 < aimcall-upload.jks | tr -d '\n'
```

In GitHub repository **Settings → Secrets and variables → Actions**, add:
- `AIMCALL_UPLOAD_KEYSTORE_BASE64`: the base64 output above.
- `AIMCALL_UPLOAD_STORE_PASSWORD`: keystore password.
- `AIMCALL_UPLOAD_KEY_ALIAS`: `aimcall-upload` (or the alias you chose).
- `AIMCALL_UPLOAD_KEY_PASSWORD`: key password.

Then run **Actions → Play Store Release Bundle → Run workflow** on the `play-store-release-prep` branch. The workflow refuses to build if any secret is missing, signs the AAB, verifies its signature and publishes an artifact with a SHA-256 file.

Do not regenerate or replace this upload key for future releases unless you intentionally use the Play Console upload-key reset process. Back it up securely.

## Before uploading to Play Console
- Create the app in the Play Console and enroll in Play App Signing.
- Confirm that `com.aimcall` is available and use exactly this package ID.
- Upload the signed AAB from the workflow artifact.
- Complete App content declarations, content rating, target audience, ads declaration, Data safety, app access/reviewer instructions and any foreground-service declarations shown by Play Console.
- Provide a working SIP test account and reviewer instructions if the reviewer cannot reach the app's calling features without one. Do not publish personal SIP credentials.
- Publish the privacy policy at a stable public HTTPS URL and enter that URL in Play Console. Replace the contact placeholder in `docs/privacy-policy.html` first.
- Add the same privacy-policy URL inside the app's visible UI before production release.
- Supply store listing icon, feature graphic, screenshots, app title, short and full descriptions, support contact and developer details.
- Test the signed release build on physical devices: registration, incoming/outgoing calls, two-way audio, remote/local hangup, hold, Bluetooth/speaker/earpiece routing, screen-off continuity, optional recording, permission denial, process recreation and Android 16 behavior.
- Review Linphone SDK GPLv3 obligations before distribution. Confirm the source code, license notices and corresponding-source availability are compliant, or obtain a suitable commercial license.

## Store listing draft
**App name:** AimCall

**Short description (80 characters max):**
SIP calling with call controls, contact suggestions and private on-device history.

**Full description:**
AimCall is an Android SIP softphone that connects to the SIP/VoIP service you choose. Configure your SIP account, register with your provider and manage voice calls from a clean, modern dialer.

Features:
- Make and receive SIP voice calls using your configured provider.
- Use Android Telecom integration and ongoing-call controls.
- Browse recent calls, search history and manage call records on your device.
- Find contacts and number suggestions (with Contacts permission).
- Use mute, hold/resume, DTMF keypad and supported audio routes.
- Save private call notes on your device.
- Optionally record a call manually and save it in app-specific storage.

A SIP/VoIP service account and internet connection are required. Call availability, service charges, network quality and incoming-call delivery depend on your SIP provider and device configuration. AimCall is not a telephone service provider.

Call recording is optional. Always obtain the consent required by applicable law before recording another participant.

## Release blockers that require the publisher
- A real upload keystore and the four GitHub Actions secrets above.
- A monitored privacy contact email and a publicly hosted privacy policy.
- A Play Console developer account, identity verification and app declarations.
- A reviewer SIP test account or a clear test path.
- Legal review of Linphone SDK GPLv3 distribution obligations.
- Final physical-device regression test and Play Console pre-launch report review.


## Native library and Android 16 checks
- CI builds an unsigned release AAB preview and inspects every bundled ELF LOAD segment. The build fails if any native library has a LOAD alignment below 16 KB.
- The signed Play release workflow repeats the 16 KB check before publishing its artifact.
- AGP 8.9.1 is above the Android Gradle Plugin minimum for API 36 and supports the 16 KB bundle packaging path. Still review the Play Console App Bundle Explorer compatibility report and test on a 16 KB emulator/device before production rollout.
- If Linphone's prebuilt native libraries fail the alignment gate, do not upload that bundle. Upgrade to a Linphone SDK release with 16 KB-compatible native binaries or obtain a vendor rebuild, then repeat the audio regression tests.


## Local signed APK and AAB builds

The same upload keystore environment variables used by CI can sign both release formats. Never commit the keystore or passwords.

Linux/macOS example (set the values in your shell or a protected CI secret store):

```bash
export AIMCALL_UPLOAD_STORE_FILE=/secure/path/aimcall-upload.jks
export AIMCALL_UPLOAD_STORE_PASSWORD='your-keystore-password'
export AIMCALL_UPLOAD_KEY_ALIAS='aimcall-upload'
export AIMCALL_UPLOAD_KEY_PASSWORD='your-key-password'

gradle --no-daemon :app:assembleRelease
gradle --no-daemon :app:bundleRelease
```

Outputs:
- APK: `app/build/outputs/apk/release/app-release.apk`
- AAB: `app/build/outputs/bundle/release/app-release.aab`

The APK is for direct installation/testing. The AAB is the preferred Google Play upload format. Keep the same upload key for future updates.

## SIP transport security

TLS protects SIP signalling only. SRTP protects RTP media. Both are opt-in in AimCall and require explicit support/configuration from the SIP provider. TLS certificate and hostname verification remain enabled. When SRTP is enabled, AimCall marks SRTP as mandatory so it will not silently fall back to unencrypted media.

## FCM push gateway prerequisites

FCM is disabled by default. To prepare the app:
1. Create a Firebase project and register the Android app using application ID `com.aimcall`.
2. Download that project's `google-services.json` and place it in `app/google-services.json`. Do not commit this file to a public repository if it contains project credentials; keep it in a protected build input/secret.
3. Build with the Google Services plugin enabled. AimCall stores the FCM registration token locally; no token is uploaded by this scaffold.
4. Ask the SIP provider whether it supports Android push for third-party SIP clients and which push gateway protocol it requires. Obtain the exact FCM payload schema, token registration endpoint, call-id/call-correlation rules, expiry/TTL, and required SIP re-registration procedure.
5. The provider or your own authenticated backend must securely associate the app's FCM token with the SIP account/device and send high-priority data messages for incoming calls. Never put SIP passwords in FCM payloads.
6. Implement and test the provider-specific token registration, token rotation, push-to-SIP wake-up and call correlation before enabling the switch for users.

**Current limitation:** this commit adds the Firebase Messaging receiver and a disabled-by-default settings switch only. It intentionally does not claim that incoming calls will ring after process death. Provider gateway compatibility, Firebase project configuration, token upload, payload parsing and background SIP wake-up are still required.

## Call quality and network handover

AimCall prefers Opus/48 kHz, then G.722/8 kHz when present in the bundled Linphone SDK. Other codecs remain enabled as fallbacks, so the negotiated codec is still determined by the provider and remote endpoint. Software echo cancellation and adaptive audio jitter compensation are enabled for subsequent calls. STUN and ICE are opt-in account settings; use the provider's STUN/TURN endpoint rather than assuming a public server.

On Android default-network changes, AimCall notifies the existing Linphone Core of network reachability and does not tear down an active call or recreate the Core. Seamless Wi-Fi/mobile handover is not guaranteed: RTP continuity depends on provider NAT/session behavior, ICE candidates, and whether the remote endpoint accepts any required SIP re-INVITE.

## Contacts and local call handling

READ_CONTACTS is requested only when the user opens Contacts or explicitly allows contact matching. Names, favorites and blocked numbers are stored/queried locally. Bangladesh mobile numbers in local 01XXXXXXXXX format are converted to +8801XXXXXXXXX when dialed. DND and blocked-number rules reject incoming calls locally. Call waiting requires provider-side support; enabling two-call capacity does not guarantee the provider will offer a second INVITE, and full multi-call hold/swap UI remains a separate integration requirement.

## Recording library

Call recordings remain in AimCall's app-private Music/AimCall folder. The Recordings tab lists WAV/MKA files and supports playback, sharing through a non-exported FileProvider, and deletion. Recording is user-initiated. Android's OS microphone privacy indicator and required foreground-service notification are not suppressed.
