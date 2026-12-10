// Pure Kotlin/JVM module: no Android dependencies, so all lookup logic is testable on the JVM.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

// Integration tests against real dictionaries (see README). Separate source set + task so
// `./gradlew test` stays fast; they reuse the unit-test helpers (JDBC driver, fixtures).
val integrationTest: SourceSet by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output + sourceSets.test.get().output
    runtimeClasspath += sourceSets.main.get().output + sourceSets.test.get().output
}
configurations[integrationTest.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[integrationTest.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())

dependencies {
    implementation(libs.kotlinx.serialization.json)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    // JdbcSqlDriver lives in :cli (it's the CLI's real driver); :core tests borrow it.
    testImplementation(project(":cli"))
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<Test>().configureEach {
    // The container's locale isn't UTF-8; without this, Japanese in test output prints as "?".
    jvmArgs("-Dfile.encoding=UTF-8", "-Dsun.stdout.encoding=UTF-8", "-Dsun.stderr.encoding=UTF-8")
    // Keep @TempDir folders and sqlite-jdbc's extracted native library out of /tmp.
    val testTmp = layout.buildDirectory.dir("tmp/test-jvm/$name").get().asFile
    systemProperty("java.io.tmpdir", testTmp.absolutePath)
    doFirst { testTmp.mkdirs() }
}

tasks.test {
    useJUnitPlatform()
    // Opt-in live check of the word audio sources (network): SENRIGAN_AUDIO_LIVE=1 ./gradlew :core:test
    environment("SENRIGAN_AUDIO_LIVE", System.getenv("SENRIGAN_AUDIO_LIVE") ?: "")
    inputs.property("audioLive", System.getenv("SENRIGAN_AUDIO_LIVE") ?: "")
}

tasks.register<Test>("integrationTest") {
    description = "Imports the real dictionaries named by SENRIGAN_JMDICT / SENRIGAN_JITENDEX and benchmarks lookups."
    group = "verification"
    testClassesDirs = integrationTest.output.classesDirs
    classpath = integrationTest.runtimeClasspath
    useJUnitPlatform()
    maxHeapSize = "2g"
    testLogging {
        showStandardStreams = true
        events("passed", "skipped", "failed")
    }
    outputs.upToDateWhen { false } // depends on external files via env vars
}
