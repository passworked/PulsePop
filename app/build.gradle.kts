plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "com.passworked.pulsepop"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.passworked.pulsepop"
        minSdk = 35
        targetSdk = 35
        versionCode = 2
        versionName = "1.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters.add("arm64-v8a") }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
    kotlinOptions {
        jvmTarget = "11"
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(libs.spatial.ml.securemr)
    implementation("com.pico.spatial.ml:readback")
    implementation("org.tensorflow:tensorflow-lite:2.16.1")
    implementation(libs.androidx.core.ktx)
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation(platform(libs.spatial.bom))
    implementation(libs.spatial.core)
    implementation(libs.spatial.ui.platform)
    implementation(libs.spatial.ui.foundation)
    implementation(libs.spatial.ui.design)
    implementation(libs.spatial.ui.sense)
    implementation(libs.spatial.ui.tracking)
    implementation(libs.androidx.ui.tooling)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.appcompat)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    debugImplementation(libs.androidx.ui.tooling.preview)
}

configurations.all {
    resolutionStrategy {
        exclude("androidx.compose.ui", "ui")
        exclude("androidx.compose.ui", "ui-graphics")
        exclude("androidx.compose.ui", "ui-text")
        exclude("androidx.compose.foundation", "foundation")
    }
}

// The calibration graph uses PICO OS symbols. Never put these declarations into APK DEX.
val cameraSignatures = tasks.register<JavaCompile>("compileCameraSignatures") {
    source(fileTree("platform-api") { include("**/*.java") })
    classpath = files(android.bootClasspath)
    destinationDirectory.set(layout.buildDirectory.dir("calibration/classes"))
    sourceCompatibility = "11"
    targetCompatibility = "11"
}
val cameraApi = tasks.register<Jar>("cameraApi") {
    from(cameraSignatures.flatMap { it.destinationDirectory })
    archiveFileName.set("camera-compile-only.jar")
    destinationDirectory.set(layout.buildDirectory.dir("calibration"))
}
dependencies { compileOnly(files(cameraApi)) }
