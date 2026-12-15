plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val appVersionName = System.getenv("APP_VERSION") ?: "0.1.0"
val appVersionCode = (System.getenv("APP_VERSION_CODE") ?: "1").toInt()
val keystorePath: String? = System.getenv("KEYSTORE_PATH")?.takeIf { File(it).exists() }

android {
    namespace = "dev.deckterm"
    compileSdk = 35
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "dev.deckterm"
        minSdk = 26
        // targetSdk 28 on purpose: Android 10+ (targetSdk >= 29) blocks exec() of
        // files in the app data dir, which proot needs to run programs inside the rootfs.
        // This means the app is for sideloading / GitHub releases, not Google Play.
        targetSdk = 28
        versionCode = appVersionCode
        versionName = appVersionName

        ndk { abiFilters += listOf("arm64-v8a") }
        externalNativeBuild {
            cmake { arguments += listOf("-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON") }
        }
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = File(keystorePath)
                storePassword = System.getenv("KS_PASS")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KS_PASS")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Without secrets the release APK is signed with the debug key so it still installs.
            signingConfig = if (keystorePath != null) signingConfigs.getByName("release")
            else signingConfigs.getByName("debug")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // libproot.so must be extracted to nativeLibraryDir so it can be executed.
    packaging { jniLibs { useLegacyPackaging = true } }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("org.tukaani:xz:1.10")
}
