// Pure Kotlin/JVM module: the ocr.json model, Lens client and normalizer, tap mapping, runs,
// sentences and look-back lookup. No Android dependencies, so it is tested on the JVM against
// the same fixtures/ as the Python prototype. This code is the source of truth for that logic.
plugins {
    alias(libs.plugins.kotlin.jvm)
    // Generates JSON (de)serializers for @Serializable classes at compile time (no reflection).
    alias(libs.plugins.kotlin.serialization)
    // Generates Kotlin classes for src/main/proto/lens/lens_ocr.proto (the Lens request and
    // response messages) at build time.
    alias(libs.plugins.wire)
}

wire {
    kotlin {}
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":core"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.wire.runtime)

    // Lookup tests use the CLI's JDBC SQLite driver and the prototype's dictionary database.
    testImplementation(project(":cli"))
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

val fixturesDir = rootProject.layout.projectDirectory.dir("fixtures")
// Captures from real games: kept in the development repo only (not published). Tests that need
// one of them skip when the folder is missing.
val privateFixturesDir = rootProject.layout.projectDirectory.dir("fixtures-private")

tasks.test {
    useJUnitPlatform()
    jvmArgs("-Dfile.encoding=UTF-8", "-Dsun.stdout.encoding=UTF-8", "-Dsun.stderr.encoding=UTF-8")
    systemProperty("senrigan.fixtures", fixturesDir.asFile.absolutePath)
    systemProperty("senrigan.privateFixtures", privateFixturesDir.asFile.absolutePath)
    // Optional: lookup tests skip when this database is missing (see prototype/README.md).
    systemProperty("senrigan.dictsDb", rootProject.layout.projectDirectory.file("prototype/.cache/dicts.db").asFile.absolutePath)
    inputs.dir(fixturesDir).withPathSensitivity(PathSensitivity.RELATIVE)
    // A file tree, not inputs.dir: the folder may not exist (then the tree is just empty).
    inputs.files(fileTree(privateFixturesDir)).withPathSensitivity(PathSensitivity.RELATIVE)
    // Opt-in test that uploads a synthetic fixture to Google Lens (see LensClientLiveTest).
    environment("SENRIGAN_LENS_LIVE", System.getenv("SENRIGAN_LENS_LIVE") ?: "")
    val testTmp = layout.buildDirectory.dir("tmp/test-jvm").get().asFile
    systemProperty("java.io.tmpdir", testTmp.absolutePath)
    doFirst { testTmp.mkdirs() }
}
