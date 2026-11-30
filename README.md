# AimCall

AimCall is an Android SIP softphone built with Kotlin, Jetpack Compose, and the Liblinphone Android SDK.

## Current implementation

- SIP registration over UDP with configurable server and port.
- Encrypted SIP account persistence using Android Keystore-backed AES-GCM.
- SIP engine lifecycle managed by a started/bound Android service.
- Incoming and outgoing audio calls, answer/end, microphone mute/unmute, and DTMF.
- AndroidX Core-Telecom integration and audio endpoint selection.
- Android managed `PhoneAccount` and `ConnectionService` for outgoing and incoming calls through the system dialer (OEM/device validation pending).
- External Telecom calls use Telecom-owned audio routing; registration wait has a timeout and cancellation path.
- Active-call foreground notification with call actions and a partial wake lock.
- Scrollable dark Compose UI with human-readable call states and call duration.
- Persistent call history (up to 50 records), search, filters, sorting, summary counts, redial, copy, per-entry delete, clear-all, and CSV sharing.
- GitHub Actions workflow for debug APK builds.

## Important limitations

- A successful CI build does not prove audio, Bluetooth routing, screen-off continuity, or background behavior on a physical device. These must be tested on the target phone.
- Incoming-call delivery after the app process is killed is not guaranteed. Provider-supported push integration has not been confirmed.
- The current workflow produces a debug APK. A signed release build and release verification are still pending.
- SIP port 5060 is a configurable initial default and should be confirmed with the SIP provider.

See [the technical review and phased roadmap](docs/TECHNICAL_REVIEW_AND_ROADMAP.md) for the remaining work and test plan.

## Build

Open the project in Android Studio with JDK 17, or use the GitHub Actions workflow to build a debug APK.

Never commit SIP passwords, API keys, signing keys, or other credentials.

## SDK licensing

The Liblinphone Android SDK used by this project is documented as GPLv3. Review the GPLv3 obligations or obtain an appropriate commercial license before distributing a production build. See the [official Liblinphone 5.5 API documentation](https://download.linphone.org/releases/docs/liblinphone/5.5/java/index.html).


## Use AimCall from Android's default dialer

After saving a SIP account, AimCall registers **AimCall (SIP)** as an Android Telecom calling account. Enable it in Android Settings under **Calling accounts** (the menu name varies by device). Then choose AimCall (SIP) when the default Phone app offers a calling-account selector. The system Phone app and OEM decide whether to show a per-call picker or remember a preferred account.

AimCall does not replace the default dialer. Microphone permission must already be granted and the SIP account must be registered. AimCall also submits incoming SIP calls to Android Telecom for the system incoming-call UI. If the device/OEM rejects that surface, the app falls back to its in-app call UI. Device validation is required because account visibility, incoming-call presentation, audio routing, and picker behavior vary by OEM.
