plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val releaseKeystorePath = System.getenv("CRONOSZIP_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
val releaseKeystorePassword = System.getenv("CRONOSZIP_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
val releaseKeyAlias = System.getenv("CRONOSZIP_KEY_ALIAS")?.takeIf { it.isNotBlank() }
val releaseKeyPassword = System.getenv("CRONOSZIP_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
val hasReleaseSigning = releaseKeystorePath != null &&
    releaseKeystorePassword != null &&
    releaseKeyAlias != null &&
    releaseKeyPassword != null

val resolvedVersionName = System.getenv("CRONOSZIP_VERSION_NAME")
    ?.takeIf { it.isNotBlank() } ?: "1.3.9"
val resolvedVersionCode = System.getenv("CRONOSZIP_VERSION_CODE")?.toIntOrNull() ?: run {
    val parts = resolvedVersionName
        .removePrefix("v")
        .removePrefix("V")
        .substringBefore('-')
        .substringBefore('+')
        .split('.')
        .map { it.toIntOrNull() ?: 0 }
    val major = parts.getOrElse(0) { 1 }.coerceAtLeast(0)
    val minor = parts.getOrElse(1) { 0 }.coerceIn(0, 999)
    val patch = parts.getOrElse(2) { 0 }.coerceIn(0, 999)
    // Offset stays strictly above prior epoch-minute versionCodes (~29.96M)
    30_000_000 + major * 1_000_000 + minor * 1_000 + patch
}

android {
    namespace = "com.cronosmanager.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.cronosmanager.app"
        minSdk = 26
        targetSdk = 35
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName
        val githubRepo = (System.getenv("GITHUB_REPOSITORY") ?: "gamingwithrevals-arch/Cronos-Manager-").trim()
        buildConfigField("String", "GITHUB_REPO", "\"$githubRepo\"")
        resourceConfigurations += listOf("en")
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = (project.findProperty("universalApk") as? String)?.toBoolean() == true
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(requireNotNull(releaseKeystorePath))
                storePassword = requireNotNull(releaseKeystorePassword)
                keyAlias = requireNotNull(releaseKeyAlias)
                keyPassword = requireNotNull(releaseKeyPassword)
            }
        }
    }

    buildTypes {
        debug {
            // Uses Android's default debug keystore (never the release key)
        }
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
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
                "META-INF/CHANGES",
                "META-INF/README*",
                "META-INF/*.version",
                "META-INF/versions/**",
                "META-INF/proguard/**",
                "META-INF/com.android.tools/**",
                "**/*.proto",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
                "META-INF/INDEX.LIST",
                "META-INF/BCKEY.*",
            )
        }
    }
}

val appProjectPath = project.path
gradle.taskGraph.whenReady {
    val needsReleaseSigning = allTasks.any { task ->
        task.path == "$appProjectPath:assembleRelease" ||
            task.path == "$appProjectPath:bundleRelease"
    }
    if (needsReleaseSigning) {
        if (!hasReleaseSigning) {
            throw org.gradle.api.GradleException(
                "Release signing credentials are missing. Set CRONOSZIP_KEYSTORE_PATH, " +
                    "CRONOSZIP_KEYSTORE_PASSWORD, CRONOSZIP_KEY_ALIAS, and CRONOSZIP_KEY_PASSWORD.",
            )
        }
        val ksFile = file(requireNotNull(releaseKeystorePath))
        if (!ksFile.isFile) {
            throw org.gradle.api.GradleException("Release keystore file not found at: ${ksFile.absolutePath}")
        }
    }
}

configurations.configureEach {
    resolutionStrategy {
        force(
            "org.jetbrains.kotlin:kotlin-stdlib:2.0.21",
            "org.jetbrains.kotlin:kotlin-stdlib-jdk7:2.0.21",
            "org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.0.21",
            "com.squareup.okhttp3:okhttp:4.12.0",
        )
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
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.commons.net)
    implementation(libs.okhttp)
    implementation(libs.play.services.cronet)
    implementation(libs.cronet.okhttp)
    implementation(libs.rikka.shizuku.api)
    implementation(libs.rikka.shizuku.provider)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)

    implementation(libs.zxing.android.embedded)
    implementation(libs.zxing.core)
    implementation(libs.android.apksig)
    implementation(libs.haze)
    implementation(libs.hiddenapibypass)
    implementation(libs.pdfbox.android)
    constraints {
        implementation(libs.bcprov.jdk15to18) {
            because("Override vulnerable transitive Bouncy Castle 1.72 pulled by pdfbox-android 2.0.27.0")
        }
        implementation(libs.bcpkix.jdk15to18) {
            because("Override vulnerable transitive Bouncy Castle 1.72 pulled by pdfbox-android 2.0.27.0")
        }
        implementation(libs.bcutil.jdk15to18) {
            because("Override vulnerable transitive Bouncy Castle 1.72 pulled by pdfbox-android 2.0.27.0")
        }
    }

    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation("junit:junit:4.13.2")
    testImplementation(libs.okhttp.mockwebserver)
}
