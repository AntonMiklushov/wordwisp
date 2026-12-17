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

tasks.test { useJUnit { excludeCategories("com.miklushov.wordwisp.engine.Slow") } }

val slowTest by tasks.registering(Test::class) {
    description = "Long sweeps (release gate)"
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnit { includeCategories("com.miklushov.wordwisp.engine.Slow") }
    shouldRunAfter(tasks.test)
}
