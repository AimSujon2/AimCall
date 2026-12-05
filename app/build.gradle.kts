plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

//}

val uploadStoreFile = System.getenv("AIMCALL_UPLOAD_STORE_FILE")
val uploadStorePassword = System.getenv("AIMCALL_UPLOAD_STORE_PASSWORD")
val uploadKeyAlias = System.getenv("AIMCALL_UPLOAD_KEY_ALIAS")
val uploadKeyPassword = System.getenv("AIMCALL_UPLOAD_KEY_PASSWORD")
val hasUploadSigning = listOf(
    uploadStoreFile, uploadStorePassword, uploadKeyAlias, uploadKeyPassword
).all { !it.isNullOrBlank() }

android {
    namespace = "com.aimcall"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aimcall"
        minSdk = 26
        targetSdk = 36
        versionCode = 4
        versionName = "0.4.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // AimCall currently targets 64-bit Android devices. Exclude the bundled 32-bit ZXing binary, which is not 16 KB ELF-page aligned.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    buildFeatures { compose = true }

    // Play App Bundles let Google Play generate device-optimised APKs for each ABI.
    // Do not restrict the bundle to the developer's current test phone.
    if (hasUploadSigning) {
        signingConfigs {
            create("playRelease") {
                storeFile = file(uploadStoreFile!!)
                storePassword = uploadStorePassword
                keyAlias = uploadKeyAlias
                keyPassword = uploadKeyPassword
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasUploadSigning) {
                signingConfig = signingConfigs.getByName("playRelease")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.core:core:1.15.0")
    implementation("androidx.core:core-telecom:1.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.linphone:linphone-sdk-android:5.5.42")
    implementation(platform("com.google.firebase:firebase-bom:33.10.0"))
    implementation("com.google.firebase:firebase-messaging")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
