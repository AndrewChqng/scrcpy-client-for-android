import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.scrcpy.remote.core"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        noCompress += "scrcpy-server-v5.0.1"
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

tasks.withType<Test>().configureEach {
    val module = layout.projectDirectory
    inputs.dir(module.dir("src/main/assets"))
        .withPropertyName("sourceAssets").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(module.dir("src/main/java"))
        .withPropertyName("sourceCode").withPathSensitivity(PathSensitivity.RELATIVE)
}

dependencies {
    api(project(":libadb"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.conscrypt.android)
    implementation(libs.bouncycastle.pkix)

    testImplementation(libs.junit)
}
