plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin {
    jvmToolchain(17)
}

application {
    mainClass = "com.miklushov.wordwisp.tools.MainKt"
}

dependencies {
    implementation(project(":engine"))
}
