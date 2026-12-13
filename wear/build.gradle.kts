import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val androidCompileSdk = rootProject.extra["androidCompileSdk"] as Int
val androidWearMinSdk = rootProject.extra["androidWearMinSdk"] as Int
val scrcpyServerVersion = rootProject.extra["scrcpyServerVersion"] as String
val jvmTargetVersion = rootProject.extra["jvmTarget"] as String
val javaVersion = rootProject.extra["javaVersion"] as JavaVersion
val releaseStorePath = (rootProject.extra["releaseStorePath"] as String).takeIf { it.isNotBlank() }
val releaseStore = releaseStorePath?.let { rootProject.file(it) }
val releaseStorePassword = (rootProject.extra["releaseStorePassword"] as String).takeIf { it.isNotBlank() }
val releaseKeyAlias = (rootProject.extra["releaseKeyAlias"] as String).takeIf { it.isNotBlank() }
val releaseKeyPassword = (rootProject.extra["releaseKeyPassword"] as String).takeIf { it.isNotBlank() }

android {
    namespace = "com.scrcpy.remote.wear"
    compileSdk = androidCompileSdk

    defaultConfig {
        applicationId = "com.andrewchqng.scrcpyremote"
        minSdk = androidWearMinSdk
        targetSdk = 36
        versionCode = rootProject.extra["appVersionCode"] as Int
        versionName = rootProject.extra["appVersionName"] as String
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        create("release") {
            storeFile = releaseStore
            storePassword = releaseStorePassword
            keyAlias = releaseKeyAlias
            keyPassword = releaseKeyPassword
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
        create("localRelease") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    compileOptions {
        sourceCompatibility = javaVersion
        targetCompatibility = javaVersion
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        noCompress += "scrcpy-server-v$scrcpyServerVersion"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.fromTarget(jvmTargetVersion)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material.icons.core)
    implementation(libs.androidx.wear.compose.material)
    implementation(libs.androidx.wear.compose.foundation)
    implementation(libs.androidx.wear.tiles)
    implementation(libs.androidx.wear.protolayout)
    implementation(libs.androidx.wear.protolayout.material)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.play.services.wearable)

    testImplementation(libs.junit)
}

tasks.configureEach {
    if (name in setOf("assembleRelease", "bundleRelease", "installRelease", "packageRelease")) {
        dependsOn(":app:validatePublishableReleaseSigning")
    }
}
