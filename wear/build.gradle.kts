import com.android.bundle.Commands.BuildApksResult
import com.android.bundle.Targeting.SdkVersionTargeting
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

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

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = true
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
    implementation(libs.zxing.core)

    testImplementation(libs.junit)
}

tasks.configureEach {
    if (name in setOf("assembleRelease", "bundleRelease", "installRelease", "packageRelease")) {
        dependsOn(":app:validatePublishableReleaseSigning")
    }
}

val preBundleCleanupNames = setOf("buildLocalReleasePreBundle", "buildReleasePreBundle")
tasks.matching { it.name in preBundleCleanupNames }.configureEach {
    val variantCap = if (name.contains("LocalRelease")) "LocalRelease" else "Release"
    mustRunAfter("package$variantCap")
    doFirst {
        val variantDir = if (name.contains("LocalRelease")) "localRelease" else "release"
        val minifyTask = if (name.contains("LocalRelease")) "minifyLocalReleaseWithR8" else "minifyReleaseWithR8"
        val dir = layout.buildDirectory
            .dir("intermediates/shrunk_resources_proto_format/$variantDir/$minifyTask")
            .get()
            .asFile
        dir.listFiles()
            ?.filter { it.name.endsWith(".ap_") && !it.name.contains("universal") }
            ?.forEach { it.delete() }
    }
}

val configuredAppId = android.defaultConfig.applicationId ?: "com.andrewchqng.scrcpyremote"
listOf("debug" to "Debug", "localRelease" to "LocalRelease", "release" to "Release").forEach { (variantLower, variantCap) ->
    tasks.register("package${variantCap}Apks") {
        if (variantCap == "Release") {
            dependsOn(":app:validatePublishableReleaseSigning")
        }
        dependsOn("makeApkFromBundleFor$variantCap")
        mustRunAfter("package$variantCap", "create${variantCap}ApkListingFileRedirect")
        val inputApks = layout.buildDirectory.file(
            "intermediates/apks_from_bundle/$variantLower/makeApkFromBundleFor$variantCap/bundle.apks",
        )
        val outputApks = layout.buildDirectory.file("outputs/apks/$variantLower/wear-$variantLower.apks")
        inputs.file(inputApks)
        outputs.file(outputApks)
        doLast {
            val inFile = inputApks.get().asFile
            val outFile = outputApks.get().asFile
            outFile.parentFile.mkdirs()

            ZipFile(inFile).use { zipIn ->
                val tocEntry = zipIn.getEntry("toc.pb")
                    ?: error("Missing toc.pb in ${inFile.absolutePath}")
                val originalToc = zipIn.getInputStream(tocEntry).use { BuildApksResult.parseFrom(it) }
                require(originalToc.variantCount > 0) {
                    "Expected at least one variant in ${inFile.absolutePath}"
                }
                val primaryVariant = originalToc.getVariant(0)
                val pathRemap = LinkedHashMap<String, String>()

                val remappedApkSets = primaryVariant.apkSetList.map { apkSet ->
                    val remappedDescriptions = apkSet.apkDescriptionList.map { desc ->
                        val newPath = if (desc.hasSplitApkMetadata() && desc.splitApkMetadata.isMasterSplit) {
                            "splits/$configuredAppId-base.apk"
                        } else {
                            val splitId = desc.splitApkMetadata.splitId.ifEmpty {
                                desc.path.substringAfterLast('/').removePrefix("base-")
                            }
                            "splits/$splitId.apk"
                        }
                        pathRemap[desc.path] = newPath
                        desc.toBuilder().setPath(newPath).build()
                    }
                    apkSet.toBuilder()
                        .clearApkDescription()
                        .addAllApkDescription(remappedDescriptions)
                        .build()
                }

                val cleanVariant = primaryVariant.toBuilder()
                    .setTargeting(
                        primaryVariant.targeting.toBuilder()
                            .setSdkVersionTargeting(
                                SdkVersionTargeting.newBuilder()
                                    .addValue(primaryVariant.targeting.sdkVersionTargeting.getValue(0))
                                    .build(),
                            )
                            .build(),
                    )
                    .clearVariantNumber()
                    .clearApkSet()
                    .addAllApkSet(remappedApkSets)
                    .build()
                val cleanToc = originalToc.toBuilder()
                    .clearVariant()
                    .addVariant(cleanVariant)
                    .clearLocalTestingInfo()
                    .build()

                ZipOutputStream(outFile.outputStream().buffered()).use { zipOut ->
                    fun writeStoredEntry(name: String, bytes: ByteArray) {
                        val crc = CRC32().apply { update(bytes) }.value
                        val entry = ZipEntry(name).apply {
                            method = ZipEntry.STORED
                            size = bytes.size.toLong()
                            compressedSize = bytes.size.toLong()
                            this.crc = crc
                            time = 347158860000L
                        }
                        zipOut.putNextEntry(entry)
                        zipOut.write(bytes)
                        zipOut.closeEntry()
                    }

                    writeStoredEntry("toc.pb", cleanToc.toByteArray())
                    for ((oldPath, newPath) in pathRemap) {
                        val entry = zipIn.getEntry(oldPath)
                            ?: error("Missing split entry $oldPath in ${inFile.absolutePath}")
                        val bytes = zipIn.getInputStream(entry).use { it.readBytes() }
                        writeStoredEntry(newPath, bytes)
                    }
                }
            }
        }
    }
}
