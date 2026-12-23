import java.security.MessageDigest
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

val scrcpyServerVersion = rootProject.extra["scrcpyServerVersion"] as String
val androidCompileSdk = rootProject.extra["androidCompileSdk"] as Int
val androidPhoneMinSdk = rootProject.extra["androidPhoneMinSdk"] as Int
val jvmTargetVersion = rootProject.extra["jvmTarget"] as String
val javaVersion = rootProject.extra["javaVersion"] as JavaVersion
val scrcpySubmoduleDir = rootProject.layout.projectDirectory.dir("third_party/scrcpy")
val scrcpyGeneratedAssetsDir = layout.buildDirectory.dir("generated/scrcpy-assets")
val scrcpyGeneratedSrcDir = layout.buildDirectory.dir("generated/scrcpy-src")

val buildScrcpyServer by tasks.registering {
    group = "build"
    description = "Builds scrcpy-server v$scrcpyServerVersion from third_party/scrcpy/server"

    val scriptFile = scrcpySubmoduleDir.file("server/build_without_gradle.sh")
    val serverSrcDir = scrcpySubmoduleDir.dir("server/src")
    val outAssetsDir = scrcpyGeneratedAssetsDir
    val outSrcDir = scrcpyGeneratedSrcDir
    val tmpBuildDir = layout.buildDirectory.dir("intermediates/scrcpy-server-build")

    inputs.file(scriptFile).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(serverSrcDir).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(outAssetsDir)
    outputs.dir(outSrcDir)

    doLast {
        val sdkDir = System.getenv("ANDROID_HOME")
            ?: System.getenv("ANDROID_SDK_ROOT")
            ?: "${System.getProperty("user.home")}/Android/Sdk"
        val platformsDir = File(sdkDir, "platforms")
        val buildToolsDir = File(sdkDir, "build-tools")
        val platform = System.getenv("ANDROID_PLATFORM")
            ?: listOf("37.2", "37.0", "37", "36")
                .firstOrNull { File(platformsDir, "android-$it").isDirectory }
            ?: error("No suitable Android platform found in $platformsDir")
        val buildTools = System.getenv("ANDROID_BUILD_TOOLS")
            ?: listOf("37.0.0", "36.0.0", "35.0.0")
                .firstOrNull { File(buildToolsDir, it).isDirectory }
            ?: error("No suitable Android build-tools found in $buildToolsDir")

        val javaBin = File(System.getProperty("java.home"), "bin").absolutePath
        val buildTmp = tmpBuildDir.get().asFile
        buildTmp.deleteRecursively()
        buildTmp.mkdirs()

        val pb = ProcessBuilder("bash", scriptFile.asFile.absolutePath)
        pb.environment().apply {
            put("ANDROID_HOME", sdkDir)
            put("ANDROID_PLATFORM", platform)
            put("ANDROID_BUILD_TOOLS", buildTools)
            put("BUILD_DIR", buildTmp.absolutePath)
            put("PATH", "$javaBin:${get("PATH") ?: ""}")
        }
        pb.redirectErrorStream(true)
        val proc = pb.start()
        val output = proc.inputStream.bufferedReader().readText()
        val exitCode = proc.waitFor()
        if (exitCode != 0) {
            throw GradleException("build_without_gradle.sh failed ($exitCode):\n$output")
        }

        val builtServer = File(buildTmp, "scrcpy-server")
        if (!builtServer.isFile) {
            throw GradleException("Expected built server at ${builtServer.absolutePath}")
        }

        val assetsDir = outAssetsDir.get().asFile.apply { mkdirs() }
        assetsDir.listFiles { f -> f.name.startsWith("scrcpy-server-v") }?.forEach { it.delete() }
        val targetAsset = File(assetsDir, "scrcpy-server-v$scrcpyServerVersion")
        builtServer.copyTo(targetAsset, overwrite = true)

        val bytes = targetAsset.readBytes()
        val sha256 = MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

        val metaDir = File(outSrcDir.get().asFile, "com/scrcpy/remote/scrcpy").apply { mkdirs() }
        File(metaDir, "BundledScrcpyServerMeta.kt").writeText(
            """
            package com.scrcpy.remote.scrcpy

            internal object BundledScrcpyServerMeta {
                const val VERSION: String = "$scrcpyServerVersion"
                const val SHA256: String = "$sha256"
                const val SIZE: Int = ${bytes.size}
            }
            """.trimIndent() + "\n"
        )
    }
}

android {
    namespace = "com.scrcpy.remote.core"
    compileSdk = androidCompileSdk

    defaultConfig {
        minSdk = androidPhoneMinSdk
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        resValue("string", "server_v50", "scrcpy $scrcpyServerVersion")
    }

    sourceSets["main"].apply {
        assets.srcDir(scrcpyGeneratedAssetsDir)
        java.srcDir(scrcpyGeneratedSrcDir)
    }

    compileOptions {
        sourceCompatibility = javaVersion
        targetCompatibility = javaVersion
    }

    androidResources {
        noCompress += "scrcpy-server-v$scrcpyServerVersion"
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.fromTarget(jvmTargetVersion)
    }
}

tasks.named("preBuild").configure {
    dependsOn(buildScrcpyServer)
}

tasks.withType<KotlinCompile>().configureEach {
    dependsOn(buildScrcpyServer)
}

tasks.withType<Test>().configureEach {
    dependsOn(buildScrcpyServer)
    val module = layout.projectDirectory
    val sourceAssetsDir = module.dir("src/main/assets")
    if (sourceAssetsDir.asFile.exists()) {
        inputs.dir(sourceAssetsDir)
            .withPropertyName("sourceAssets").withPathSensitivity(PathSensitivity.RELATIVE)
    }
    inputs.dir(scrcpyGeneratedAssetsDir)
        .withPropertyName("generatedAssets").withPathSensitivity(PathSensitivity.RELATIVE)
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
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
}
