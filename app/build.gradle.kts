import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// FCM push needs a Firebase config. Drop google-services.json (gitignored)
// into app/ to enable it; without the file the plugin is skipped, Firebase is
// never initialised, and the app builds and runs with push off.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
} else {
    logger.lifecycle("app/google-services.json missing: building without FCM push.")
}

// Release signing comes from a gitignored keystore.properties at the repo
// root (copy keystore.properties.example). Without it, or with a blank value
// or a missing keystore file, assembleRelease builds an unsigned APK and
// debug builds are unaffected.
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.isFile) file.inputStream().use { load(it) }
}
val releaseStoreFile = keystoreProperties.getProperty("storeFile")?.trim().orEmpty()
    .takeIf { it.isNotEmpty() }
    ?.let { rootProject.file(it) }
    ?.takeIf { it.isFile }
val hasReleaseSigning = releaseStoreFile != null &&
    listOf("storePassword", "keyAlias", "keyPassword").all {
        !keystoreProperties.getProperty(it).isNullOrBlank()
    }
if (!hasReleaseSigning) {
    logger.lifecycle("keystore.properties missing or incomplete: release APK/AAB will be unsigned.")
}

android {
    namespace = "net.nilgiri.imclient"
    compileSdk = 36
    // NDK r29 (Android #20): AGP uses its llvm-objcopy / llvm-strip to pull the
    // native debug symbols of the bundled .so files into the release AAB.
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "net.nilgiri.imclient"
        minSdk = 26
        targetSdk = 36
        versionCode = 6
        versionName = "0.1.3"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
            // R8 + resource shrinking (Android #20): the mapping file is packed
            // into the AAB so Play can deobfuscate crashes and ANRs.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Native debug symbols (Android #20): FULL keeps function names plus
            // file/line info when the .so carries it; packed into the AAB. The
            // only native libs here (androidx graphics-path and DataStore) ship
            // pre-stripped, so AGP finds nothing to extract until a dependency
            // or app code bundles an unstripped .so.
            ndk {
                debugSymbolLevel = "FULL"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        // VERSION_NAME / VERSION_CODE for the launch splash's version line.
        buildConfig = true
    }
}

// Replaces the deprecated android { kotlinOptions { } } block (Android #2).
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    // Phase 1 3D raid viewport. Materials in assets/materials were compiled
    // with matc from Filament 1.71.6 so the runtime package matches.
    implementation(libs.filament.android)
    implementation(libs.filament.utils.android)
    implementation(libs.filament.gltfio.android)

    testImplementation(libs.junit)

    // FCM push. Safe without google-services.json: every call is guarded.
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
}
