import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    // Put on the classpath here, applied below only when Firebase is set up.
    id("com.google.gms.google-services") apply false
    id("com.google.firebase.crashlytics") apply false
}

// Firebase needs app/google-services.json. Without it the app builds and runs, and
// Analytics, Remote Config and Crashlytics do nothing.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
    apply(plugin = "com.google.firebase.crashlytics")
}

// Keys come from local.properties (not in git) or the environment. AdMob falls back to
// Google's test IDs, so a build without keys only ever shows test ads.
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun key(name: String, fallback: String = ""): String =
    listOf(localProps.getProperty(name), System.getenv(name.uppercase().replace('.', '_')))
        .firstOrNull { !it.isNullOrBlank() } ?: fallback

// The upload key for Google Play. Without it, release builds are left unsigned, as in CI.
val signingKeys = listOf("release.storeFile", "release.storePassword", "release.keyAlias", "release.keyPassword")
    .map { key(it) }
val canSign = signingKeys.all { it.isNotEmpty() }

// Says so when a release build would earn nothing or could not be uploaded.
gradle.taskGraph.whenReady {
    if (allTasks.any { it.path == ":app:bundleRelease" || it.path == ":app:assembleRelease" }) {
        val adKeys = listOf("admob.appId", "admob.banner", "admob.interstitial", "admob.rewarded", "admob.appOpen")
        // Google's test IDs count as missing: a release with them earns nothing.
        val missing = (adKeys + "revenuecat.apiKey").filter { key(it).isEmpty() || key(it).contains("3940256099942544") } +
            listOfNotNull("app/google-services.json".takeUnless { file("google-services.json").exists() })
        if (missing.isNotEmpty()) logger.warn("Not ready for Google Play. Missing keys: ${missing.joinToString()}")
        if (!canSign) logger.warn("Not ready for Google Play. This release build is not signed.")
    }
}

android {
    namespace = "com.manjulkadyan.unblend"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.manjulkadyan.unblend"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        manifestPlaceholders["admobAppId"] = key("admob.appId", "ca-app-pub-3940256099942544~3347511713")
        buildConfigField("String", "ADMOB_BANNER", "\"${key("admob.banner", "ca-app-pub-3940256099942544/9214589741")}\"")
        buildConfigField("String", "ADMOB_INTERSTITIAL", "\"${key("admob.interstitial", "ca-app-pub-3940256099942544/1033173712")}\"")
        buildConfigField("String", "ADMOB_REWARDED", "\"${key("admob.rewarded", "ca-app-pub-3940256099942544/5224354917")}\"")
        buildConfigField("String", "ADMOB_APP_OPEN", "\"${key("admob.appOpen", "ca-app-pub-3940256099942544/9257395921")}\"")
        buildConfigField("String", "REVENUECAT_API_KEY", "\"${key("revenuecat.apiKey")}\"")
    }

    signingConfigs {
        if (canSign) create("release") {
            storeFile = rootProject.file(signingKeys[0])
            storePassword = signingKeys[1]
            keyAlias = signingKeys[2]
            keyPassword = signingKeys[3]
        }
    }

    buildTypes {
        // Debug builds always use Google's test ads. Real ads on a developer's own phone count
        // as invalid traffic and can get the AdMob account suspended.
        debug {
            manifestPlaceholders["admobAppId"] = "ca-app-pub-3940256099942544~3347511713"
            buildConfigField("String", "ADMOB_BANNER", "\"ca-app-pub-3940256099942544/9214589741\"")
            buildConfigField("String", "ADMOB_INTERSTITIAL", "\"ca-app-pub-3940256099942544/1033173712\"")
            buildConfigField("String", "ADMOB_REWARDED", "\"ca-app-pub-3940256099942544/5224354917\"")
            buildConfigField("String", "ADMOB_APP_OPEN", "\"ca-app-pub-3940256099942544/9257395921\"")
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }


    // Lists English, Korean, Vietnamese and Hindi in the phone's per-app language setting.
    androidResources {
        generateLocaleConfig = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core"))

    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.core:core-splashscreen:1.2.0")
    // Reads the location and camera data in JPEG, PNG, WebP and HEIC photos.
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Face detection for the face blur. Google Play services downloads and keeps the model, so it
    // adds under 1 MB here. The bundled com.google.mlkit:face-detection adds about 7 MB.
    implementation("com.google.android.gms:play-services-mlkit-face-detection:17.1.0")
    implementation("com.google.android.gms:play-services-base:18.5.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")

    // Runs AI models on the phone with the LiteRT copy in Google Play services, which keeps the
    // app small. Do not add com.google.ai.edge.litert:litert next to it.
    implementation("com.google.android.gms:play-services-litert:17.0.0")

    // Finds text in photos, on the phone. Google Play services holds the models (about 4 MB a
    // script), so each line here adds only a few hundred KB.
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.2")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition-devanagari:16.0.2")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition-korean:16.0.2")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition-japanese:16.0.2")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition-chinese:16.0.2")

    // Google Play's in-app review prompt.
    implementation("com.google.android.play:review-ktx:2.0.2")

    // Video: frame-by-frame removal on the GPU, sound kept as is.
    val media3 = "1.5.1"
    implementation("androidx.media3:media3-transformer:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    implementation("androidx.media3:media3-common:$media3")
    // Plays the cleaned video before it is saved. The transformer already brings it in.
    implementation("androidx.media3:media3-exoplayer:$media3")

    // Firebase: usage events, remote flags and crash reports. No image ever leaves the phone.
    implementation(platform("com.google.firebase:firebase-bom:35.3.0"))
    implementation("com.google.firebase:firebase-analytics")
    implementation("com.google.firebase:firebase-config")
    implementation("com.google.firebase:firebase-crashlytics")

    // AdMob ads, and Google's consent form for the EEA and the UK.
    implementation("com.google.android.gms:play-services-ads:25.6.0")
    implementation("com.google.android.ump:user-messaging-platform:4.0.0")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")

    // RevenueCat: Pro subscriptions through Google Play Billing.
    implementation("com.revenuecat.purchases:purchases:11.10.0")
}
