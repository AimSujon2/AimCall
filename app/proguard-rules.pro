# Liblinphone uses JNI and reflective access to parts of its native bridge.
# Keep the SDK API and native bridge classes intact in minified release builds.
-keep class org.linphone.** { *; }
-keep interface org.linphone.** { *; }
-keepclasseswithmembers class * {
    native <methods>;
}

# Preserve Android Telecom service and connection implementations.
-keep class com.aimcall.AimCallConnectionService { *; }
-keep class com.aimcall.telecom.** { *; }
