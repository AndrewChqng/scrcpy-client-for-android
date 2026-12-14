import java.util.Properties

// AGP 8.13's bundled R8 cannot parse Kotlin 2.4 metadata, which it reports as a warning while
// silently losing Kotlin-aware optimization on a build that is actually shipped minified. Pin a
// newer R8 so the release artifact is shrunk by a version that understands the metadata.
buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath(libs.android.r8)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

val releaseSigningProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
fun releaseSigningInput(key: String, env: String): String? =
    releaseSigningProperties.getProperty(key)?.takeIf { it.isNotBlank() }
        ?: providers.environmentVariable(env).orNull?.takeIf { it.isNotBlank() }

extra["releaseStorePath"] = releaseSigningInput("storeFile", "SCRCPY_KEYSTORE").orEmpty()
extra["releaseStorePassword"] = releaseSigningInput("storePassword", "SCRCPY_KEYSTORE_PASSWORD").orEmpty()
extra["releaseKeyAlias"] = releaseSigningInput("keyAlias", "SCRCPY_KEY_ALIAS").orEmpty()
extra["releaseKeyPassword"] = releaseSigningInput("keyPassword", "SCRCPY_KEY_PASSWORD").orEmpty()
extra["scrcpyServerVersion"] = "5.1"
extra["androidCompileSdk"] = 36
extra["androidPhoneMinSdk"] = 26
extra["androidWearMinSdk"] = 30
extra["jvmTarget"] = "17"
extra["appVersionCode"] = 87
extra["appVersionName"] = "3.9.0"
extra["javaVersion"] = JavaVersion.toVersion("17")
