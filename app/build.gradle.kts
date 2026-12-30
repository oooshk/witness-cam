plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.oooshk.witnesscam"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.oooshk.witnesscam"
        minSdk = 29
        targetSdk = 35
        // CI sets GITHUB_RUN_NUMBER, so the version matches the "build N" release name.
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = build
        versionName = "build $build"

        // Dropbox app key: a public identifier (sign-in uses PKCE, no secret), built in so users
        // just tap "Sign in with Dropbox". Set in gradle.properties; DROPBOX_APP_KEY overrides it.
        val dropboxKey = (System.getenv("DROPBOX_APP_KEY")?.takeIf { it.isNotBlank() }
            ?: project.findProperty("dropboxAppKey")?.toString()).orEmpty().trim()
        buildConfigField("String", "DROPBOX_APP_KEY", "\"$dropboxKey\"")
        manifestPlaceholders["dropboxKey"] = dropboxKey
    }

    signingConfigs {
        // A fixed debug key for local development builds only. It's public, so CI never
        // publishes builds signed with it.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        // The release key is committed encrypted (signing/release.jks.enc); CI decrypts it to
        // RELEASE_KEYSTORE using the RELEASE_KEY_PASSPHRASE secret, which is also its password.
        val releaseStore = System.getenv("RELEASE_KEYSTORE")
        val releasePass = System.getenv("RELEASE_KEY_PASSPHRASE")
        if (releaseStore != null && releasePass != null) {
            create("release") {
                storeFile = file(releaseStore)
                storePassword = releasePass
                keyAlias = "witnesscam"
                keyPassword = releasePass
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            // Without the release key (local builds) fall back to the debug key; CI never
            // publishes such a build.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    packaging {
        // Shipped identically by several Bouncy Castle jars.
        resources.excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
    }
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
}

dependencies {
    val camerax = "1.5.0"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-video:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("androidx.camera:camera-effects:$camerax")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.concurrent:concurrent-futures-ktx:1.2.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")

    // RFC 3161 trusted timestamps.
    implementation("org.bouncycastle:bcpkix-jdk18on:1.79")
    implementation("com.dropbox.core:dropbox-android-sdk:7.0.0")
    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
