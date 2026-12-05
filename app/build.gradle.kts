plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.miklushov.wordwisp"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.miklushov.wordwisp"
        minSdk = 26
        targetSdk = 37
        versionCode = 13
        versionName = "0.6.5"
    }

    val releaseStore = providers.gradleProperty("wordwisp.storeFile").orNull?.takeIf { it.isNotBlank() }
    val releasePassword = providers.gradleProperty("wordwisp.passwordFile").orNull?.takeIf { it.isNotBlank() }
    val releaseAlias = providers.gradleProperty("wordwisp.keyAlias").orNull?.takeIf { it.isNotBlank() }
    val releaseSigning = listOf(releaseStore, releasePassword, releaseAlias)
    require(releaseSigning.all { it == null } || releaseSigning.none { it == null }) {
        "Set all three Wordwisp release signing properties or leave all three unset."
    }
    if (releaseStore != null && releasePassword != null && releaseAlias != null) {
        signingConfigs.create("release") {
            storeFile = file(releaseStore)
            storePassword = providers.fileContents(layout.projectDirectory.file(releasePassword))
                .asText.get().trimEnd('\r', '\n')
            keyAlias = releaseAlias
            keyPassword = storePassword
            enableV1Signing = false
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            vcsInfo { include = false }
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Gradle's default test heap (512 MB) ran out in full runs: Robolectric keeps much of it live.
        unitTests.all { it.maxHeapSize = "1536m" }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    implementation(project(":engine"))
    implementation(libs.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.window)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test)
    debugImplementation(libs.compose.ui.test.manifest)
}
