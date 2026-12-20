plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.cronosmanager.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.cronosmanager.app"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.currentTimeMillis() / 60_000L).toInt()
        versionName = System.getenv("CRONOSZIP_VERSION_NAME") ?: "0.5.1"
        val githubRepo = (System.getenv("GITHUB_REPOSITORY") ?: "gamingwithrevals-arch/cronos_manager-").trim()
        buildConfigField("String", "GITHUB_REPO", "\"$githubRepo\"")
        resourceConfigurations += listOf("en")

    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("CRONOSZIP_KEYSTORE_PATH") ?: "cronoszip-release.keystore"
            storeFile = file(keystorePath)
            storePassword = System.getenv("CRONOSZIP_KEYSTORE_PASSWORD") ?: "cronoszip123"
            keyAlias = System.getenv("CRONOSZIP_KEY_ALIAS") ?: "cronoszip"
            keyPassword = System.getenv("CRONOSZIP_KEY_PASSWORD") ?: "cronoszip123"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("release")
        }
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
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
            useLegacyPackaging = false
        }
        resources {
            excludes += listOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
            )
        }
    }
}

dependencies {
    implementation("org.tukaani:xz:1.10")
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.commons.net)
    implementation(libs.rikka.shizuku.api)
    implementation(libs.rikka.shizuku.provider)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)

    implementation(libs.zxing.android.embedded)
    implementation(libs.zxing.core)
    implementation(libs.android.apksig)

    debugImplementation(libs.androidx.compose.ui.tooling)
}
