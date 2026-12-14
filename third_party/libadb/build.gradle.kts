plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.muntashirakon.adb"
    compileSdk = rootProject.extra["androidCompileSdk"] as Int
    defaultConfig { minSdk = rootProject.extra["androidPhoneMinSdk"] as Int }
    compileOptions {
        val javaVersion = rootProject.extra["javaVersion"] as JavaVersion
        sourceCompatibility = javaVersion
        targetCompatibility = javaVersion
    }
}

dependencies {
    implementation(libs.androidx.annotation)
    implementation(libs.bouncycastle.pkix)

    testImplementation(libs.junit)
}
