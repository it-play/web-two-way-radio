plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

kotlin { jvmToolchain(25) }

application { mainClass.set("radio.AppKt") }

dependencies {
    implementation(project(":shared"))
    implementation(libs.vaxcer)
    implementation(libs.vaxcer.data)
    implementation(libs.vaxcer.data.flyway)
    implementation(libs.coroutines.core)
    runtimeOnly(libs.flyway.postgresql)
    runtimeOnly(libs.postgresql.jdbc)
    runtimeOnly(libs.postgresql.r2dbc)

    testImplementation(kotlin("test"))
    testImplementation(libs.coroutines.test)
    testImplementation(libs.vaxcer.test)
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test { useJUnitPlatform() }

// Keeps recordings in /data of the repository, which git ignores.
tasks.named<JavaExec>("run") { workingDir = rootDir }
