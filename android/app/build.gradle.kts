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

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        jvmToolchain(17)
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2025.06.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
}
