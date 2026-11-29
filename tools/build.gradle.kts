plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin {
    jvmToolchain(17)
}

application {
    applicationDefaultJvmArgs = listOf("-Xmx1g")
    mainClass = "com.miklushov.wordwisp.tools.MainKt"
}

dependencies {
    implementation(project(":engine"))
    implementation(libs.gson)
    testImplementation(libs.junit)
}
