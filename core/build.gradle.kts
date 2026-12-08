import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
}

// Shared lineup logic: JVM for the Android app, JS for the web app (:web).
kotlin {
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        testRuns["test"].executionTask.configure {
            useJUnitPlatform()
            // Tests validate the real map files in /data.
            systemProperty("dataDir", rootProject.file("data").absolutePath)
        }
    }
    js(IR) { browser() }

    sourceSets {
        commonMain.dependencies { api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3") }
        jvmTest.dependencies { implementation(kotlin("test")) }
    }
}

// CI and docs run `:core:test`; in a multiplatform module the JVM tests are `jvmTest`.
tasks.register("test") { dependsOn("jvmTest") }
