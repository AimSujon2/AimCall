# AimCall technical review and phased completion plan

Review date: 2026-11-29

## Confirmed user-device observations
- SIP registration succeeds against the user's ISP account.
- Outgoing call setup succeeds.
- Remote audio is audible on AimCall.
- The remote party can hear the user on Zoiper, while AimCall initially had a one-way microphone issue.
- The user suspects audio/call behavior may stop after the display turns off. This must be reproduced and tested; it is not yet confirmed.

## Current implementation audit
- `SipEngine` and its Linphone Core are owned by `MainActivity`, not an Android Service. This is the largest lifecycle weakness for sustained background operation.
- `MainActivity.onDestroy()` calls `unregister()`. Activity destruction therefore tears down SIP registration and active calls. Screen-off alone does not normally destroy an Activity, but process/lifecycle changes can.
- The app declares foreground-service permissions but does not declare or implement a foreground service. Those permissions alone do not keep a call alive.
- No ongoing-call notification exists.
- No Android Telecom / Core-Telecom integration exists yet.
- The UI displays raw Linphone enum names, has no explicit human-readable call progress, and uses a non-scrollable vertical layout that can overflow on smaller displays.
- Credentials are session-only. They are not committed, but reconnect after process death is not implemented.
- Incoming-call push is not available from the current provider setup based on the user's Zoiper observation; Zoiper push proxy is subscription locked. Do not promise reliable incoming calls after process death.
- The SIP port 5060 remains an unverified initial default.

## Audio API review
- Linphone 5.5 CallParams documentation says `setMicEnabled` applies when creating the call; after call creation the live call should be controlled with `Call.setMicrophoneMuted`.
- The Core exposes `setMicEnabled` for the active call and `configureAudioSession()` for audio-session setup.
- The current microphone fix uses explicit audio-enabled/mic-enabled CallParams, selects the default input device when available, and explicitly unmutes the live Call. CI compiled this change successfully. It still requires real-device two-way audio verification.
- Do not assume that a successful compile proves microphone capture, routing, or screen-off behavior.

## Phased completion plan

### Phase 1: Stabilize current call path
- Verify latest audio patch on the user's phone.
- Add clear call-state labels: Calling, Ringing, Connected, In call, Ended, and useful failure text.
- Add call duration, mute state, speaker route, and DTMF only after their SDK behavior is verified.
- Test incoming and outgoing calls, two-way audio, mute/unmute, speaker, Bluetooth, and network changes.

### Phase 2: Move SIP Core into a long-lived service
- Move ownership of Linphone Core out of Activity into a bound/started Android Service.
- Keep Activity recreation and UI navigation from destroying SIP registration or an active call.
- During an active call, start a user-visible foreground service with the correct microphone service type and ongoing notification. Start it while the Activity is visible and microphone permission is granted, respecting Android's while-in-use restrictions.
- Do not misuse the phoneCall foreground-service type: Android requires MANAGE_OWN_CALLS or the default-dialer role and a Telecom ConnectionService for that type.
- Test screen off/on, app background, Activity recreation, battery saver, and process death on the target phone.

### Phase 3: Android call integration
- Integrate AndroidX Core-Telecom / ConnectionService for system call surfaces, audio endpoint selection, Bluetooth, and call concurrency.
- Decide whether default-dialer role is necessary; do not request it unless the feature set genuinely requires it.

### Phase 4: Product-quality UI and account management
- Rebuild the Compose UI with responsive scrolling, clear account state, call controls, call progress, settings, and error surfaces.
- Add encrypted credential storage only after defining a secure local account model.
- Add call history and DTMF, then optional recording with explicit user controls and platform/legal limitations.

### Phase 5: Release readiness
- Build debug and signed release variants.
- Verify supported Android versions and device-specific behavior.
- Review Liblinphone SDK GPLv3 obligations or commercial licensing before distributing the APK.
- Provide release APK, version, SHA-256, and a test report.

## Current gate
The microphone configuration change at commit `00d3be232c415f6931a2f49a74ba748ac0da9a18` compiled successfully in GitHub Actions and produced a debug artifact. It has not yet been verified on the user's device. The artifact is a debug build, not a final release.
