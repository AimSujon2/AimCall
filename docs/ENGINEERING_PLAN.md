# AimCall engineering plan

## Current baseline
- Android application: Kotlin + Jetpack Compose.
- Namespace/application ID: `com.aimcall`.
- Minimum Android API: 26; compile/target API: 35.
- Linphone Android SDK dependency is now declared at pinned stable version `5.5.42`, using Linphone's official Maven repository. Dependency resolution/build has not yet been verified by CI.
- The app now has a first SIP account setup screen and a Liblinphone-backed registration path. It accepts username/password at runtime, uses UDP, applies a 60-second registration expiry, and displays registration-state callbacks.
- Added initial call control: outgoing `inviteAddress`, incoming `Call.State` callback, answer, and terminate actions. The UI requests microphone permission before placing/answering calls.
- Applied the supplied Zoiper STUN endpoint (`stun.zoiper.com:3478`) through Liblinphone `NatPolicy` with STUN enabled.
- Added a microphone mute/unmute control for active calls. The state resets when a call ends.
- Current call implementation is foreground-only. Android Telecom, background incoming-call service/push, speaker/Bluetooth routing, DTMF, call history, and recording remain unimplemented.
- Build status: the initial registration milestone has a successful GitHub Actions build. Builds for the newer call-control commits were still running when this note was prepared. No device-level SIP test has been performed.

## Implementation progress (2026-11-29)
- Added `SipEngine` around Liblinphone `Core`, `Account`, `AuthInfo`, and `CoreListenerStub` APIs.
- Added a first account configuration UI with the provider host prefilled, UDP transport, 60-second expiry, and a configurable port field. The initial port value 5060 is explicitly marked unverified.
- Credentials are currently held in the app process only and are not persisted. They are not included in source code.
- No APK has been built or tested from this change yet. The next gate is a successful CI compile, followed by registration testing on the user's phone.

## SDK licensing
- Liblinphone 5.5 Android SDK documentation identifies the SDK as GPLv3. Before distributing a production APK, review GPLv3 source-disclosure obligations and whether a commercial license is needed for the intended distribution model. Do not assume the SDK is permissively licensed.

## Target architecture
1. **SIP engine**: Liblinphone/Liblinphone SDK is the leading candidate because it provides a SIP-based media stack, Kotlin/Java bindings, audio calling, and documented Android support. Pin a verified stable SDK version only after checking its Maven coordinates, ABI coverage, Android requirements, and license obligations.
2. **Account layer**: accept SIP identity, domain/proxy, transport, and password locally; never commit credentials or log secrets. Store credentials using Android Keystore-backed encryption.
3. **Call domain layer**: expose explicit registration and call states; serialize SIP core access; handle network changes, timeouts, re-registration, and teardown.
4. **Android call integration**: prefer AndroidX Core-Telecom for call lifecycle, system call surfaces, audio endpoints, Bluetooth, and call concurrency. Keep app UI as the primary UI unless a managed dialer role is explicitly required.
5. **Incoming-call delivery**: use provider-supported SIP push/proxy integration where available. Do not claim reliable incoming calls after process death until the ISP's SIP infrastructure is verified. A permanent registration/foreground service is the fallback and has battery implications.
6. **Persistence**: Room for call history and preferences; encrypted account secrets; no sensitive SIP data in analytics or crash logs.
7. **Recording**: opt-in only, visible recording state and local disclosure. Validate two-way audio capture on each supported Android/OEM path; do not promise universal recording.
8. **Quality**: unit tests for state transitions and validation; instrumentation tests for Telecom permissions/lifecycle; CI build; manual SIP registration, inbound/outbound, audio-route, network-switch, process-death, and battery tests.

## Known provider configuration (from user's Zoiper screenshots/settings)
- SIP host/registrar shown: `103.170.231.10`.
- SIP account transport type: **UDP**.
- User confirms Zoiper shows the SIP account as **Registered**. This confirms the current Zoiper account can register, but does not by itself prove the exact server port or incoming-call reachability.
- User confirms **incoming calls also arrive successfully in Zoiper**. This establishes inbound calling works in the current Zoiper/provider setup, but AimCall must still implement and independently verify inbound call handling, background delivery, and audio.
- Registration expiry: `60` seconds.
- Keep-alive timeout: provider/client default.
- STUN: use default; server `stun.zoiper.com`, port `3478`, refresh period `30` seconds.
- Zoiper Connectivity screen separately shows Push transport TCP, but Push Proxy is locked behind a subscription. This is not the SIP account transport.
- Username is visible in the user's screenshot but must not be copied into source control or logs. Password is masked and must be entered locally in the app.
- The Zoiper Host field contains only the IP address, with no explicit port shown. Use UDP port 5060 only as an initial default-port test; the provider's actual port remains unverified until registration succeeds or the ISP confirms it.
- Outbound proxy, codec preferences, provider push support, and the enabled states of RPORT/STUN advanced options remain unverified.

## Release gates
- Debug and release builds pass CI.
- No credentials in source, logs, or repository history.
- SIP registration and inbound/outbound call tests pass against the user's provider.
- Bluetooth, speaker, mute, DTMF, hold, and disconnect verified on target hardware.
- Incoming-call behavior after app swipe-away/reboot is tested with provider push support or documented fallback.
- Release APK is signed and its SHA-256 checksum is provided.

## Remaining provider information required before final integration
- SIP server port and optional outbound proxy.
- Allowed codecs and any account-specific NAT restrictions.
- Whether the provider supports a push service other than Zoiper's subscription-based push proxy, or requires persistent registration.

**Do not place SIP passwords, authentication tokens, or private provisioning files in this repository.**
