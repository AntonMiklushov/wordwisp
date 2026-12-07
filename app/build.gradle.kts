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
        versionCode = 16
        versionName = "0.7.2"
    }

    // "wordwisp" holds the app certificate, "wordwisp.upload" the separate Play upload key.
    fun signing(name: String, prefix: String): com.android.build.api.dsl.ApkSigningConfig? {
        val (store, password, alias) = listOf("storeFile", "passwordFile", "keyAlias")
            .map { key -> providers.gradleProperty("$prefix.$key").orNull?.takeIf { it.isNotBlank() } }
        if (store == null && password == null && alias == null) return null
        require(store != null && password != null && alias != null) {
            "Set all three $prefix signing properties or leave all three unset."
        }
        return signingConfigs.create(name) {
            storeFile = file(store)
            storePassword = providers.fileContents(layout.projectDirectory.file(password))
                .asText.get().trimEnd('\r', '\n')
            keyAlias = alias
            keyPassword = storePassword
            enableV1Signing = false
        }
    }

    // Signing is per store, so the release build type sets none.
    flavorDimensions += "store"
    productFlavors {
        create("fdroid") {
            dimension = "store"
            signingConfig = signing("release", "wordwisp")
            buildConfigField("boolean", "CHAOS", "true")
            buildConfigField("String", "STORE_URL", "\"https://github.com/AntonMiklushov/wordwisp/releases\"")
        }
        create("play") {
            dimension = "store"
            signingConfig = signing("upload", "wordwisp.upload")
            buildConfigField("boolean", "CHAOS", "false")
            buildConfigField("String", "STORE_URL", "\"https://play.google.com/store/apps/details?id=com.miklushov.wordwisp\"")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            vcsInfo { include = false }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Gradle's default test heap (512 MB) ran out in full runs: Robolectric keeps much of it live.
        unitTests.all { it.maxHeapSize = "1536m" }
        unitTests.all { it.systemProperty("wordwisp.storeShots", providers.systemProperty("wordwisp.storeShots").getOrElse("false")) }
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
