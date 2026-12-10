import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val keystoreProperties = Properties()
val keystorePropertiesFile = rootProject.file("key.properties")
if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(FileInputStream(keystorePropertiesFile))
}

android {
    namespace = "wrklabs.chess"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "wrklabs.chess"
        minSdk = 28
        targetSdk = 37
        versionCode = 10
        versionName = "1.10"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            // Phones are arm64. `-Pabi=x86_64` builds for the emulator, which runs arm64 code only through a translator that ONNX Runtime does not survive.
            abiFilters.addAll(((findProperty("abi") as String?) ?: "arm64-v8a").split(","))
        }
    }

    signingConfigs {
        create("release") {
            keyAlias = keystoreProperties.getProperty("keyAlias")
            keyPassword = keystoreProperties.getProperty("keyPassword")
            val storePath = keystoreProperties.getProperty("storeFile")
            storeFile = if (storePath != null) rootProject.file(storePath) else null
            storePassword = keystoreProperties.getProperty("storePassword")
        }
    }

    buildTypes {
        release {
            if (keystorePropertiesFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
    // The pictures the board scanner is tested on are shared between the unit tests and the on-device tests.
    sourceSets.getByName("androidTest").assets.srcDir("src/test/shared")
    sourceSets.getByName("test").resources.srcDir("src/test/shared")
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

// The file is named for what is in it, so builds for the phone and for the emulator sit side by side:
// chess-reviews-1.4-arm64-v8a-release.apk, chess-reviews-1.4-x86_64-release.apk (and the .aab the same way).
base.archivesName.set("chess-reviews-${android.defaultConfig.versionName}-${(findProperty("abi") as String?) ?: "arm64-v8a"}")

// Each release build is also copied to dist/, which Gradle does not clear, so the phone and emulator builds stay side by side.
val keepReleaseApk by tasks.registering(Copy::class) {
    from(layout.buildDirectory.dir("outputs/apk/release")) { include("*.apk") }
    into(rootProject.layout.projectDirectory.dir("dist"))
}
tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(keepReleaseApk) }

dependencies {
    // Something in the tree pulls in fragment 1.1.0, which Play flags as outdated.
    implementation("androidx.fragment:fragment:1.8.9")
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.billing.ktx)
    implementation(libs.androidx.datastore.preferences)
    // Maia-3, the model of how people at a given rating move.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.31.1")

    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}