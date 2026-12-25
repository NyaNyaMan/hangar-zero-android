plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.hangarzero.android"
    compileSdk = 35

    val envVersionName = System.getenv("HZ_VERSION_NAME")?.trim()?.takeIf { it.isNotEmpty() }
    val envVersionCode = System.getenv("HZ_VERSION_CODE")?.trim()?.toIntOrNull()

    defaultConfig {
        applicationId = "com.hangarzero.android"
        minSdk = 26
        targetSdk = 35
        versionCode = envVersionCode ?: 4
        versionName = envVersionName ?: "0.1.3"

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    val keystorePath = System.getenv("ANDROID_KEYSTORE_PATH")?.trim().orEmpty()
    val storePasswordEnv = System.getenv("ANDROID_STORE_PASSWORD").orEmpty()
    val keyAliasEnv = System.getenv("ANDROID_KEY_ALIAS")?.trim().orEmpty()
    val keyPasswordEnv = System.getenv("ANDROID_KEY_PASSWORD").orEmpty()
    val hasReleaseSigning = keystorePath.isNotEmpty() &&
        file(keystorePath).isFile &&
        storePasswordEnv.isNotEmpty() &&
        keyAliasEnv.isNotEmpty() &&
        keyPasswordEnv.isNotEmpty()

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = storePasswordEnv
                keyAlias = keyAliasEnv
                keyPassword = keyPasswordEnv
            }
        }
    }

    buildTypes {
        release {
            // Keep R8 off for initial release stability (youtubedl-android / Jackson reflection).
            isMinifyEnabled = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val ytdlpVersion = "0.18.1"
    implementation("io.github.junkfood02.youtubedl-android:library:$ytdlpVersion")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:$ytdlpVersion")

    val composeBom = platform("androidx.compose:compose-bom:2025.02.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    val media3Version = "1.5.1"
    implementation("androidx.media3:media3-transformer:$media3Version")
    implementation("androidx.media3:media3-effect:$media3Version")
    implementation("androidx.media3:media3-common:$media3Version")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
