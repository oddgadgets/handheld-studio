import java.util.Properties

// The release key lives outside the repo, in ~/.camdump. Without it, builds fall back to the debug key
// (fine for trying things out, but Android won't install them over a release build).
val signing = Properties().apply {
    File(System.getProperty("user.home"), ".camdump/signing.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.oddgadgets.handheldstudio"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.oddgadgets.handheldstudio"
        minSdk = 29
        targetSdk = 36
        versionCode = 246
        versionName = "0.6.12"
        // The app updates itself from GitHub; in the Play build only Play does (see the play build type).
        buildConfigField("boolean", "SELF_UPDATE", "true")
    }

    signingConfigs {
        if (signing.isNotEmpty()) create("release") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (signing.isNotEmpty()) "release" else "debug")
        }
        // Google Play: ./gradlew bundlePlay. The same app without the self-updater and its permissions (src/play).
        create("play") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            buildConfigField("boolean", "SELF_UPDATE", "false")
        }
    }

    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.11.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("com.github.mik3y:usb-serial-for-android:3.9.0")
    // The old Windows sharing (SMB 1) a New 3DS uses; its own servlet part isn't used.
    implementation("jcifs:jcifs:1.3.17") { exclude(group = "javax.servlet") }
    implementation("androidx.camera:camera-camera2:1.5.1")
    implementation("androidx.camera:camera-lifecycle:1.5.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // the real org.json, since Android's is a stub in unit tests
}
