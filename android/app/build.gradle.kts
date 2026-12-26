plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// GitHub passes its run number, which only ever goes up, so every build installs over the one before it
val build = providers.gradleProperty("buildNumber").map { it.toInt() }.getOrElse(1)

android {
    namespace = "io.github.sinayanaik.expenses"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "io.github.sinayanaik.expenses"          // registered with Google under the signing key: never change it
        minSdk = 26
        // Not 37: Android 17 withholds messages it takes for one-time codes for three hours from apps that target it
        targetSdk = 36
        versionCode = build
        versionName = "0.1.$build"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The reader of receipts is a big native library: only for phones, and x86_64 for the emulator of the phone test
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    signingConfigs {
        // In the open on purpose: every build of the trial app has the same key, so a new version installs over the old one
        create("trial") {
            storeFile = file("trial-key.p12")
            storePassword = "public-trial-key"
            keyAlias = "trial"
            keyPassword = "public-trial-key"
        }
    }
    buildTypes {
        // Left unsigned here. The workflow signs it, so Gradle and its plugins never see the key.
        release { isMinifyEnabled = false }
        // Used until a private key is set: another app id, signed with the key in this repository
        create("trial") {
            initWith(getByName("release"))
            applicationIdSuffix = ".trial"
            signingConfig = signingConfigs.getByName("trial")
            matchingFallbacks += "release"
        }
    }
    testBuildType = "trial"                                      // tests run on the build people can install

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    packaging.jniLibs.useLegacyPackaging = true                  // compressed, so the download is less than half
    lint {
        warningsAsErrors = false
        abortOnError = true
        disable += listOf("OldTargetApi", "GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }
    sourceSets.getByName("androidTest") {
        kotlin.directories += "../core/src/parity/kotlin"        // the same check the desktop tests run
        assets.directories += "../core/src/test/resources"
    }
    // The database tests run on the desktop (Robolectric, seconds) and again on the emulated phone (its real SQLite)
    listOf("test", "androidTest").forEach { sourceSets.getByName(it).kotlin.directories += "src/sharedTest/kotlin" }
    testOptions.unitTests.isIncludeAndroidResources = true
}

// Records the shape of each database version, so later versions can prove that they upgrade it without losing entries
ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.compose)              // screens stop working while they are not on screen
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    // Reads receipts on the phone itself. This one carries its model, so it needs no connection and no Play services download
    implementation(libs.mlkit.text.recognition)

    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.ext)
    testImplementation(libs.androidx.test.core)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test)

    androidTestImplementation(libs.androidx.test.ext)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.kotlinx.serialization.json)
}
