import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// One version for the whole project: the Windows exe, PyPI and this APK ship from the same release tag
val appVersion: String = Regex("__version__ = \"([^\"]+)\"")
    .find(rootDir.resolve("../src/mangabinder/__init__.py").readText())!!.groupValues[1]
val appVersionCode: Int = appVersion.split(".").map { it.toInt() }.let { (major, minor, patch) ->
    major * 10_000 + minor * 100 + patch
}

// The Firebase project for accounts: environment (CI secrets) or firebase.properties next to the README
// (see "Accounts and sync" there). Without it the app is built without account features.
val firebase = Properties().apply {
    rootDir.resolve("../firebase.properties").takeIf { it.exists() }?.reader()?.use { load(it) }
}
val firebaseApiKey: String = System.getenv("MANGABINDER_FIREBASE_API_KEY") ?: firebase.getProperty("apiKey", "")
val firebaseProjectId: String = System.getenv("MANGABINDER_FIREBASE_PROJECT_ID") ?: firebase.getProperty("projectId", "")
// Tests only: a stand-in server for Firebase, e.g. http://10.0.2.2:9099 (desktop/testdata/fake_firebase.py)
val firebaseTestHost: String = System.getenv("MANGABINDER_FIREBASE_TEST_HOST") ?: ""

// Release signing comes from the environment (CI secrets); without it the
// release build is signed with the debug key so it still installs.
val releaseKeystore = System.getenv("MANGABINDER_KEYSTORE")

android {
    namespace = "com.preygle.mangabinder"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.preygle.mangabinder"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersion
        buildConfigField("String", "FIREBASE_API_KEY", "\"$firebaseApiKey\"")
        buildConfigField("String", "FIREBASE_PROJECT_ID", "\"$firebaseProjectId\"")
        buildConfigField("String", "FIREBASE_TEST_HOST", "\"$firebaseTestHost\"")
        manifestPlaceholders["cleartext"] = firebaseTestHost.startsWith("http://")
    }

    // The genre guide is shared with the Windows app
    sourceSets["main"].assets.srcDir("../../desktop/web/shared")

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("MANGABINDER_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("MANGABINDER_KEY_ALIAS")
                keyPassword = System.getenv("MANGABINDER_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.navigation.compose)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.work.runtime)
    implementation(libs.datastore.preferences)
    implementation(libs.okhttp)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.coroutines.test)
}
