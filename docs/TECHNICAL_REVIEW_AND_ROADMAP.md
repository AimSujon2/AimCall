# AimCall technical review and phased completion plan

Review date: 2026-11-29
Audited against the current `main` branch after Build #82.

## Implemented in the repository

- Linphone SIP engine is owned by `SipService`, not by the Activity.
- The service is started and bound by the UI, restores the encrypted saved SIP account on startup, and uses `START_STICKY`.
- SIP credentials are stored using Android Keystore-backed AES-GCM encryption. A Forget Account action clears the saved account.
- Outgoing and incoming SIP call flows, answer/end, mute/unmute, and DTMF keypad.
- AndroidX Core-Telecom integration through `CallsManager`, including system call registration and audio endpoint selection.
- Active-call foreground notification with Answer/End actions for incoming calls and End for ongoing calls.
- Partial wake lock while the call foreground service is active, released on teardown.
- Dark, scrollable Compose UI with human-readable call labels and call duration.
- Call history (up to 50 entries), individual deletion, clear-all, search, direction/missed filters, redial, copy address, CSV sharing, summary counts, and newest/oldest sorting.
- GitHub Actions debug APK workflow.

## Verified vs. not verified

### Verified by CI
- Build #82 completed successfully, including the redial and copy actions and the fix for the preceding Kotlin compilation errors.
- Earlier successful builds compiled the service, Telecom integration, foreground notification, wake lock, encrypted account store, and call-history functions.

### Reported by the user
- SIP registration works with the user's provider.
- Calls were reported to work correctly after the microphone fix.

### Still requires real-device testing
- Two-way audio on the current Build #82 APK.
- Screen-off call audio and whether the call remains connected during extended screen-off periods.
- Incoming and outgoing calls while the app is backgrounded.
- Speaker, earpiece, wired headset, and Bluetooth route switching across different devices.
- Answer/end actions from the notification and Android system call surfaces.
- Activity recreation, battery saver, network handover, and process termination/restart.
- Correct behavior when Android or the device vendor restricts background execution.

A successful CI build proves compilation, not correct microphone capture, audio routing, or lifecycle behavior on a physical phone.

## Known limitations and release blockers

- Incoming calls after the app process is killed are not guaranteed. Reliable wake-up generally requires provider-supported push integration; the current SIP provider's push capability has not been confirmed.
- The app has no hold/resume, call waiting, attended transfer, contacts integration, or optional call recording.
- The SIP server port 5060 is still a configurable initial default, not independently confirmed as the provider's required port.
- The current workflow produces a debug APK. A signed release build, signing-key handling, versioning, and release verification are still required.
- The Linphone Android SDK is documented as GPLv3. Review GPLv3 obligations or obtain an appropriate commercial license before distributing the app.
- CI does not replace real-device testing on the target phone and Android version.

## Remaining work, in priority order

### 1. Validate core calling on the target phone
- Install the latest successful debug APK.
- Test incoming/outgoing calls, both directions of audio, mute/unmute, and screen-off continuity.
- Test speaker/earpiece/Bluetooth switching and notification actions.
- Record exact failures, Android version, and whether battery optimization is enabled.

### 2. Harden service and Telecom lifecycle
- Verify service behavior after Activity recreation and app backgrounding.
- Verify Telecom state cleanup on local hang-up, remote hang-up, failed call, and rejected Telecom registration.
- Review foreground-service promotion failures and ensure the UI reports them rather than silently swallowing them.
- Verify wake-lock acquisition/release in every call-ending path.

### 3. Complete account and network resilience
- Add explicit registration retry/backoff and a user-visible reconnect action.
- Validate UDP/STUN behavior on mobile data and Wi-Fi, including network changes.
- Confirm provider transport and SIP port requirements.

### 4. Finish product and release readiness
- Review accessibility, smaller-screen layouts, and error messages.
- Add tests for call-history persistence, filtering, sorting, deletion, and CSV escaping.
- Configure a signed release build without committing signing secrets.
- Check SDK licensing, privacy disclosures, and permissions.
- Produce a release APK, SHA-256, and a target-device test report.

## Current status

Build #82 is a successful **debug** build. It is not yet a final release APK. The next immediate gate is installing that APK on the target phone and validating two-way audio, notification controls, Bluetooth routing, and screen-off behavior before treating the calling path as complete.


## Android default-dialer SIP calling account

- Added a managed Telecom `PhoneAccount` supporting `tel` and `sip` URIs, and a `ConnectionService` entry point for outgoing calls selected from another dialer.
- External outgoing calls are bridged to the existing Linphone engine; Telecom connection state follows SIP dialing, connected, and terminal states. The duplicate Core-Telecom call surface is suppressed for externally initiated calls.
- The user must enable **AimCall (SIP)** in Android Calling accounts settings. Account-picker availability and presentation depend on the OEM dialer.
- First implementation requires validation on the target POCO: account visibility/selection, stock Phone app outgoing calls, microphone permission, cancellation, and teardown. This does not replace the default dialer or yet expose incoming SIP calls as system incoming calls.


## Follow-up Telecom implementation (2026-11-30)

Implemented in source; physical-device validation is still pending:

- Added `ConnectionService.onCreateIncomingConnection` and a system incoming-call request through `TelecomManager.addNewIncomingCall`.
- System Answer, Reject, Disconnect, and Abort actions are bridged to the Linphone SIP call. SIP media-connected and terminal states update the Telecom connection.
- External outgoing and incoming calls avoid reconfiguring Linphone's AudioManager session while Android Telecom owns call audio routing.
- External SIP registration wait now has a 30-second timeout. Cancelling during registration clears the pending destination so a late REGISTER success should not place an unexpected call.
- Foreground-service promotion failures are no longer silently treated as success for an external outgoing call; the Telecom connection receives an error instead. Incoming calls retain the in-app Telecom fallback if system incoming-call setup fails.
- Cleaned up pending registration timeout callbacks on call termination, account reset, and service destruction.

### Validation still required on POCO X4 Pro

1. Place a call from the stock Phone dialer using AimCall (SIP); verify remote microphone audio.
2. Confirm call progress, answer, remote hang-up, local hang-up, and cancellation while SIP registration is pending.
3. Receive an incoming SIP call and verify Android system incoming UI, answer/reject, and two-way audio.
4. Test screen-off, speaker/earpiece, Bluetooth, Wi-Fi/mobile-data changes, and 5+ minute call stability.
5. Test failed registration, no network, foreground-service restrictions, and OEM Telecom fallback.

CI compilation does not validate the above runtime behaviors. Incoming SIP delivery after process death still depends on provider-supported push/wake-up and is not guaranteed.


## SIP registration retry hardening (2026-11-30)

- Added bounded automatic re-registration after an unexpected SIP registration failure: 3s, 8s, and 20s delays, up to three attempts.
- A successful registration resets the retry counter. Manual connect, disconnect, forget-account, and service destruction cancel pending retry callbacks.
- Retries are suppressed while a SIP call is active or an external Android-dialer call is waiting/being handled, so a failed external call does not silently trigger a new registration attempt.
- This is a bounded retry mechanism, not a full network-state monitor. Wi-Fi/mobile-data handover and provider-specific retry behavior still require device testing.


## Registration status and manual recovery controls (2026-11-30)

- The SIP account screen now presents registration progress as an active connecting state instead of exposing the raw Linphone enum label.
- When registration fails or is cleared, the user can explicitly retry using the encrypted account already saved on the device; credentials do not need to be re-entered.
- Manual reconnect cancels any pending automatic retry and network-recovery callback before starting a fresh registration attempt.
- The Connect button is disabled while registration is in progress to reduce duplicate registration requests.
- This improves user feedback and control, but it does not prove that the provider accepts a new registration or that network recovery works on the target device.


## SIP registration startup error reporting (2026-11-30)

- Saved-account restoration now exposes an explicit registration-in-progress state and preserves startup exceptions as a user-visible Failed state.
- Manual Connect and Reconnect also catch synchronous SIP Core / PhoneAccount startup failures inside the service, publish the failure to the UI, and schedule the existing bounded retry when safe.
- This prevents the service from remaining in a stale or ambiguous state when registration fails before Linphone emits an account-state callback.
- CI compilation does not establish successful provider registration; verify with the configured SIP account on the target phone.


## Telecom lifecycle cleanup (2026-11-30)

- Core-Telecom endpoint observers and action-channel collectors are now tracked per call and cancelled when that call ends or the controller closes. Cached audio endpoints are cleared so a later call cannot inherit stale routing choices.
- Android `ConnectionService` Answer/Reject/Disconnect/Abort action delivery is guarded against service-start exceptions; a failed dispatch terminates the Telecom connection with an explicit error rather than crashing the callback.
- These are lifecycle and exception-safety improvements. Validate local/remote hang-up, rapid call retry, system Answer/Reject, and audio-route refresh on the POCO before treating Telecom integration as stable.


## Single-call lifecycle guard (2026-11-30)

- SIP outgoing call creation now checks the Linphone Core's live call state and rejects a second outgoing call while another call is active. This protects the single-call service/Telecom bridge from overlapping in-app and Android-dialer requests.
- The guard is a local safety check only; validate rapid repeated taps, simultaneous in-app and stock-dialer call attempts, and recovery after remote/local hang-up on the target device.

### Stale network recovery cancellation
- Manual SIP registration/reconnection, account unregister, and account removal now cancel any delayed network-recovery runnable and clear the stale network-loss flag.
- This prevents a delayed automatic recovery from replacing a newer manually-created SIP Core/session.

### Registration retry and network recovery guards
- Delayed network recovery now rechecks that Android still has an active network before rebuilding the SIP Core; a renewed outage leaves recovery eligible for the next availability callback.
- Duplicate registration failure callbacks no longer consume multiple entries in the bounded retry budget while a retry is already queued.

### In-app Telecom audio ownership

In-app calls are registered through `TelecomCallController`, so Android Telecom owns call coordination and audio endpoint arbitration for those calls. `SipService.makeCall` and the in-app answer callback now pass `telecomManagedAudio = true` to `SipEngine`, preventing the SIP engine from reconfiguring its own audio session and potentially competing with Telecom routing. External/system-dialer calls already use this mode. Device-level microphone, speaker, Bluetooth, and screen-off behavior still requires physical testing.

### Active-call state synchronization

`SipService` now also asserts `sipCallInProgress = true` on `Call.State.StreamsRunning`. This is an idempotent safeguard: confirmed media activity remains protected from reconnect/account-change operations even if an earlier call-init callback was missed or delivered out of order. Terminal SIP states still clear the flag.

The in-app answer fallback also explicitly uses `telecomManagedAudio = true`. If the CallsManager action channel is unavailable and the service falls back to answering directly through Liblinphone, it must not reconfigure the audio session behind Android Telecom's back.

## Security and privacy hardening (2026-11-30)

- Removed the unused `READ_CONTACTS` permission from the Android manifest. Contacts access should be requested only when a contacts feature is implemented and needs it.
- Increased the call-history retention limit from 50 to 200 entries.
- Call history is now encrypted with AES-256-GCM using a non-exportable Android Keystore key; the SharedPreferences value stores Base64 ciphertext rather than readable call addresses and metadata.
- Added a first-access migration from the previous plaintext `entries` preference. The encrypted value is committed before the legacy plaintext key is removed, so a failed migration leaves the old records in place.
- Encrypted data that fails authentication is retained rather than automatically deleted. New call records are not allowed to overwrite an unreadable encrypted history blob.
- Explicit Clear History removes both the encrypted history and any legacy plaintext key. The Keystore key remains installed for future history use.
- CI compilation is still required for these changes. Migration, tamper handling, 200-entry retention, and clear/delete behavior require automated or device-level tests before release sign-off.


## Privacy and local data controls (2026-11-30)

- Added a dedicated Privacy & Data card to the main screen with a plain-language explanation of local encryption, 200-record call-history retention, and user-initiated CSV export.
- Added direct Clear Call History and Forget Saved SIP Account actions in that section. Both reuse the existing confirmation dialogs and service-level safeguards; forgetting an account remains disabled during active calls or registration.
- Clarified that exported files, screenshots, and SIP-provider-held records are outside AimCall's local deletion controls.
- Updated the call-history counter to show the 200-record limit.
- UI text describes the intended storage behavior; verify encryption, deletion, account removal, and the confirmation flows on a physical device before release.
