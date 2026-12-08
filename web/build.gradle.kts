plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
}

// Installable web app (PWA) for iPhone and anything else with a browser.
// Dev server: ./gradlew :web:jsBrowserDevelopmentRun · Site: ./gradlew :web:jsBrowserDistribution
kotlin {
    js(IR) {
        browser {
            commonWebpackConfig { outputFileName = "app.js" }
        }
        binaries.executable()
    }
    sourceSets {
        jsMain {
            dependencies { implementation(project(":core")) }
            // Same map JSON and radar images the Android app packages as assets.
            resources.srcDir(rootProject.file("data"))
        }
    }
}
