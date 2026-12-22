plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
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
    }

    buildTypes {
        // Left unsigned here. The workflow signs it, so Gradle and its plugins never see the key.
        release { isMinifyEnabled = false }
        // For trying the app before the permanent key exists: another app id, signed with a throwaway key
        create("trial") {
            initWith(getByName("release"))
            applicationIdSuffix = ".trial"
            versionNameSuffix = "-trial"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
    testBuildType = "trial"                                      // tests run on the build people can install

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    lint {
        warningsAsErrors = false
        abortOnError = true
        disable += listOf("OldTargetApi", "GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }
    sourceSets.getByName("androidTest") {
        kotlin.directories += "../core/src/parity/kotlin"        // the same check the desktop tests run
        assets.directories += "../core/src/test/resources"
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)

    androidTestImplementation(libs.androidx.test.ext)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.kotlinx.serialization.json)
}
