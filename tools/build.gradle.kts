plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin {
    jvmToolchain(17)
}

application {
    mainClass = "dev.wordtracer.tools.MainKt"
}

dependencies {
    implementation(project(":engine"))
}
