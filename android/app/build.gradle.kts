plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.osintgram.webcam"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.osintgram.webcam"
        minSdk = 26
        targetSdk = 35
        versionCode = 6
        versionName = "2.2.0"
    }

    // Release signing is read from environment variables so no key material
    // ever lands in the repo. CI decodes the keystore and exports these.
    signingConfigs {
        create("release") {
            val path = System.getenv("KEYSTORE_PATH") ?: "release.p12"
            storeFile = rootProject.file(path)
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
            storeType = "PKCS12"
        }
    }

    buildTypes {
        release {
            // Not minified: the camera + encoder stack is the whole app, and a
            // first release is easier to support when stack traces are readable.
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName("release")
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
        buildConfig = true   // BuildConfig.VERSION_NAME, used by the updater
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)

    implementation(libs.androidx.datastore.preferences)

    // CameraX: the only way to get a device-quirk-tolerant camera pipeline with
    // a lifecycle that survives the UI (needed for screen-off streaming), while
    // Camera2Interop still exposes the manual ISO / exposure / white-balance
    // controls the app promises.
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)

    debugImplementation(libs.androidx.ui.tooling)

    testImplementation(libs.junit)
    // Real org.json on the unit-test classpath: the android.jar stub returns null.
    testImplementation(libs.json)
}
