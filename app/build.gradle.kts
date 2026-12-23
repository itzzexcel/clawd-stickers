plugins {
    id("com.android.application")
}

android {
    namespace = "dev.clawd.stickers"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.clawd.stickers"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        manifestPlaceholders["stickerContentProviderAuthority"] =
            "dev.clawd.stickers.stickercontentprovider"
        manifestPlaceholders["fileProviderAuthority"] =
            "dev.clawd.stickers.fileprovider"

        externalNativeBuild {
            cmake {
                arguments += listOf("-DCLAWD_BUILD_TESTS=OFF", "-DCMAKE_POLICY_VERSION_MINIMUM=3.5")
            }
        }
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
