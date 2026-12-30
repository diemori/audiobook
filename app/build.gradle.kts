plugins {
    alias(libs.plugins.android)
    alias(libs.plugins.compose)
    alias(libs.plugins.ksp)
}

// The only place to change the version. The code Android compares follows from it: 1.0.2 -> 10002.
val appVersion = "1.0.2"

android {
    namespace = "com.audiobook.reader"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "com.audiobook.reader"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersion.split(".").fold(0) { code, part -> code * 100 + part.toInt() }
        versionName = appVersion
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    onVariants { variant ->
        // app-debug-1.0.2.apk
        variant.outputs.forEach { it.outputFileName.set("app-${variant.name}-$appVersion.apk") }
    }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.compose)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.coroutines.guava)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    testImplementation(libs.junit)
}
