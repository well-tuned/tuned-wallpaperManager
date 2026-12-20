plugins {
    id("com.android.application")
}

android {
    namespace = "com.tarek.tunedwallpaper"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.tarek.tunedwallpaper"
        minSdk = 26
        targetSdk = 35
        versionCode = 13
        versionName = "1.10.2"
    }

    // Release signing is deliberately independent from machine-local Android debug keys.
    // GitHub Actions injects a single shared keystore and password for both Tuned apps.
    val releaseKeystorePath = providers.environmentVariable("TUNED_RELEASE_KEYSTORE_PATH").orNull
    val releasePassword = providers.environmentVariable("TUNED_RELEASE_STORE_PASSWORD").orNull
    val hasReleaseSigning = !releaseKeystorePath.isNullOrBlank() && !releasePassword.isNullOrBlank()
    signingConfigs {
        if (hasReleaseSigning) {
            create("tunedRelease") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = releasePassword
                keyAlias = "tuned-release"
                keyPassword = releasePassword
                storeType = "PKCS12"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Without the shared signing secret, Gradle produces an unsigned release.
            // Never fall back to the local debug key for a distributable APK.
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("tunedRelease")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Pure Android SDK — tiny, fast, zero bloat.
}
