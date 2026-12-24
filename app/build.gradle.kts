import com.android.build.gradle.internal.api.BaseVariantOutputImpl
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// Release signing is optional: it is configured only when all four variables are set (CI secrets).
val keystoreFile: String? = System.getenv("LUNORA_KEYSTORE_FILE")
val hasReleaseSigning = listOf("LUNORA_KEYSTORE_FILE", "LUNORA_KEYSTORE_PASSWORD", "LUNORA_KEY_ALIAS", "LUNORA_KEY_PASSWORD")
    .all { !System.getenv(it).isNullOrBlank() }

android {
    namespace = "io.github.kebasaa.lunora"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.kebasaa.lunora"
        minSdk = 29
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(keystoreFile!!)
                storePassword = System.getenv("LUNORA_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("LUNORA_KEY_ALIAS")
                keyPassword = System.getenv("LUNORA_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Reproducible, F-Droid friendly: no dependency metadata blob in the APK.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    lint {
        abortOnError = true
        checkReleaseBuilds = false
        textReport = true
        textOutput = file("stdout")
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }
    // The YAMNet model is memory-mapped from the APK, so it must be stored uncompressed.
    androidResources { noCompress += "tflite" }

    // Lunora-v0.2.0-debug.apk or Lunora-v0.2.0.apk; versionName already includes the "-debug" suffix.
    applicationVariants.all {
        val apkName = "Lunora-v$versionName.apk"
        outputs.all { (this as BaseVariantOutputImpl).outputFileName = apkName }
    }
}

// YAMNet model assets are committed with their licence (docs/decisions.md D23); refuse to build if they differ
// from the published files.
val yamnetChecksums = mapOf(
    "yamnet.tflite" to "10c95ea3eb9a7bb4cb8bddf6feb023250381008177ac162ce169694d05c317de",
    "yamnet_class_map.csv" to "cdf24d193e196d9e95912a2667051ae203e92a2ba09449218ccb40ef787c6df2",
)
val verifyYamnetAssets by tasks.registering {
    description = "Checks the SHA-256 of the bundled YAMNet model and class map."
    val dir = layout.projectDirectory.dir("src/main/assets/yamnet")
    val files = yamnetChecksums.keys.map { dir.file(it) }
    val expected = yamnetChecksums
    inputs.files(files)
    doLast {
        for (f in files) {
            val file = f.asFile
            val digest = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            val actual = digest.joinToString("") { "%02x".format(it) }
            check(actual == expected.getValue(file.name)) { "${file.name}: SHA-256 $actual does not match the published file" }
        }
    }
}
tasks.named("preBuild") { dependsOn(verifyYamnetAssets) }

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(libs.health.connect)
    implementation(libs.litert)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
