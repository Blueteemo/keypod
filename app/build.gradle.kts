plugins {
    id("com.android.application")
}

android {
    namespace = "com.keypod"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.keypod"
        minSdk = 21
        // shortcut: 34 keeps KEYCODE_BACK delivery (36 forces predictive back), raise with an OnBackInvokedCallback
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    // 1.8.0 is the last Media3 release with minSdk 21
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-session:1.8.0")
    testImplementation("junit:junit:4.13.2")
}
