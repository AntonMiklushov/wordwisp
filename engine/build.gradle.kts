plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
    sourceSets.test {
        kotlin.srcDir("src/testModes/kotlin")
    }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.gson)
}
