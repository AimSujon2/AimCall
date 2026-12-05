AimCall আইকন প্যাক
1) পুরনো আইকন মুছো: res/drawable/aimcall_icon_foreground.xml এবং পুরনো mipmap-anydpi-v26/ic_launcher*.xml
2) এই প্যাকের res ফোল্ডারের ভেতরের সব ফোল্ডার অ্যাপের res ফোল্ডারে কপি করো (একই নামের ফাইল রিপ্লেস হবে)
3) AndroidManifest-এ android:icon="@mipmap/ic_launcher" ও android:roundIcon="@mipmap/ic_launcher_round" আছে কিনা দেখো
4) ic_launcher_playstore_512.png Play Store লিস্টিংয়ের জন্য
