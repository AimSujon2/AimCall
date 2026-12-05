# Keep Linphone's JNI/reflection-facing API and generated callback types stable.
-keep class org.linphone.** { *; }
-keep interface org.linphone.** { *; }
-keep enum org.linphone.** { *; }

# AndroidX Core Telecom callbacks and platform service entry points.
-keep class androidx.core.telecom.** { *; }
-keep class com.aimcall.AimCallConnectionService { *; }
-keep class com.aimcall.AimCallFirebaseMessagingService { *; }
-keep class com.aimcall.SipService { *; }

# Firebase Messaging discovers service callbacks through Android components.
-keep class com.google.firebase.messaging.** { *; }
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod
