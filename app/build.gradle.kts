plugins { id("com.android.application") }

android {
    namespace = "inc.fun.joyride.geminilive"
    compileSdk = 37
    dependenciesInfo { includeInApk = false }
    defaultConfig {
        applicationId = "inc.fun.joyride.geminilive"
        minSdk = 33
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    val releaseStore = providers.environmentVariable("JOYRIDE_LIVE_STORE").orNull
    if (releaseStore != null) {
        signingConfigs.create("release") {
            storeFile = file(releaseStore)
            storePassword = providers.environmentVariable("JOYRIDE_LIVE_PASSWORD").get()
            keyAlias = providers.environmentVariable("JOYRIDE_LIVE_ALIAS").getOrElse("joyridelive")
            keyPassword = storePassword
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            if (releaseStore != null) signingConfig = signingConfigs.getByName("release")
        }
        debug { applicationIdSuffix = ".debug" }
    }
}

dependencies {
    implementation("androidx.activity:activity:1.13.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
