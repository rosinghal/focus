plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.focus.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.focus.android"
        minSdk = 30
        targetSdk = 35
        val (major, minor, patch) = Regex("\"version\": \"(\\d+)\\.(\\d+)\\.(\\d+)\"")
            .find(rootDir.parentFile.resolve("package.json").readText())!!.destructured
        versionCode = major.toInt() * 10000 + minor.toInt() * 100 + patch.toInt()
        versionName = "$major.$minor.$patch"
    }

    System.getenv("FOCUS_KEYSTORE")?.let { keystore ->
        signingConfigs.getByName("debug") { storeFile = file(keystore) }
    }

    buildTypes {
        // Released copies are this build type, for its signing key. Debuggable, anyone with USB debugging could read Focus's data.
        debug { isDebuggable = false }
    }

    // Not debuggable also turns lint on for every build, where it wrongly fails over the scanner library's old Fragment.
    lint { checkReleaseBuilds = false }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        jvmToolchain(17)
    }

    packaging {
        resources.excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
    }

    buildFeatures {
        compose = true
    }
}

// The repo's CHANGELOG.md ships inside the app for the What's new screen.
val changelogDir = layout.buildDirectory.dir("generated/changelog")
val copyChangelog = tasks.register<Copy>("copyChangelog") {
    from(rootDir.parentFile.resolve("CHANGELOG.md"))
    into(changelogDir)
}
android.sourceSets.getByName("main").assets.srcDir(changelogDir)
tasks.named("preBuild") { dependsOn(copyChangelog) }

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2025.06.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    // Opens Google's own scanner screen, so Focus needs no camera permission.
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
}
