# AimCall

AimCall is an Android SIP softphone project built with Kotlin, Jetpack Compose, and the Liblinphone Android SDK.

## Current implementation

- SIP account registration using runtime-entered credentials.
- UDP transport, 60-second registration expiry, and STUN configuration.
- Outgoing SIP calls and incoming-call state handling.
- Answer and end call controls.
- Microphone mute/unmute.
- Explicit audio call parameters and microphone selection for outgoing calls.
- Responsive dark Compose interface with human-readable call progress.
- GitHub Actions debug APK build.

## Current limitations

- The latest microphone configuration change has compiled, but must still be verified on the target phone for two-way audio.
- SIP Core is currently owned by the Activity. Background execution and screen-off call continuity are not production-ready.
- AndroidX Core-Telecom / ConnectionService integration and ongoing call notifications are not implemented.
- Incoming-call delivery after process death is not guaranteed. Provider push support has not been established.
- Speaker/Bluetooth endpoint controls, DTMF, hold, call history, and recording are not implemented.
- Credentials are currently session-only and are not restored after process death.
- SIP port 5060 is an initial default and has not been confirmed by the provider.

See [the technical review and phased roadmap](docs/TECHNICAL_REVIEW_AND_ROADMAP.md) for the audit and next milestones.

## Build

Open the project in Android Studio with JDK 17 and a compatible Android Gradle Plugin, or use the GitHub Actions workflow to build a debug APK.

Never commit SIP passwords, API keys, or other credentials.

## SDK licensing

The Liblinphone Android SDK used by this project is documented as GPLv3. Review the GPLv3 obligations and whether a commercial license is required before distributing a production build. See the [official Liblinphone 5.5 API documentation](https://download.linphone.org/releases/docs/liblinphone/5.5/java/index.html).
