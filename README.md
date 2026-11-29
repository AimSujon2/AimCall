# AimCall

A native Android SIP softphone focused on reliable calling, Android Telecom integration, and low background battery use.

## Current status

This repository contains the initial Android project scaffold. SIP registration, calling, push notifications, Telecom integration, and recording are planned milestones, not yet implemented.

## Planned milestones

1. Android app foundation and modern dialer UI
2. SIP account configuration and registration
3. Outgoing and incoming SIP calls
4. Android Telecom / ConnectionService integration
5. Push-based incoming call wake-up where the SIP provider supports it
6. Optional call recording, subject to Android version, device, provider, and local-law restrictions

## Build

Open this project in Android Studio with a compatible Android Gradle Plugin and JDK 17, then sync and run the `:app` configuration.

Never commit SIP passwords, API keys, or other credentials.
\n\n## SDK licensing\n\nThe Liblinphone Android SDK used by this project is documented as GPLv3. Review the license obligations and whether a commercial license is required before distributing a production build. See the [official API documentation](https://download.linphone.org/releases/docs/liblinphone/5.5/java/index.html).\n