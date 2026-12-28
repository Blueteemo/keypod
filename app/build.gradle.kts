import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.keypod"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.keypod"
        minSdk = 26
        // shortcut: 34 keeps KEYCODE_BACK delivery (36 forces predictive back), raise with an OnBackInvokedCallback
        targetSdk = 34
        versionCode = 47
        versionName = "0.37.1"
        // genres, moods and search come from Last.fm; the key lives in the untracked local.properties (or LASTFM_API_KEY)
        val lastFmKey = rootProject.file("local.properties").takeIf { it.exists() }
            ?.let { f -> Properties().apply { f.inputStream().use(::load) }.getProperty("LASTFM_API_KEY") }
            ?: System.getenv("LASTFM_API_KEY").orEmpty()
        buildConfigField("String", "LASTFM_API_KEY", "\"${lastFmKey.trim().filter(Char::isLetterOrDigit)}\"")
    }

    // three builds, one code base: each only changes the layout used when the phone can't be recognised
    flavorDimensions += "input"
    productFlavors {
        create("titan") { dimension = "input"; buildConfigField("String", "DEFAULT_PROFILE", "\"SCROLL_ASSIST\"") }
        create("keyboard") { dimension = "input"; buildConfigField("String", "DEFAULT_PROFILE", "\"QWERTY\"") }
        create("keypad") { dimension = "input"; buildConfigField("String", "DEFAULT_PROFILE", "\"KEYPAD\"") }
    }

    // release key lives outside the repo; without it release builds fall back to the debug key
    val keyProps = Properties().apply {
        file(System.getProperty("user.home") + "/.local/share/keypod/signing.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
    }
    signingConfigs {
        keyProps.getProperty("KEYPOD_STORE")?.let { store ->
            create("release") {
                storeFile = file(store)
                storePassword = keyProps.getProperty("KEYPOD_PASS")
                keyAlias = "keypod"
                keyPassword = keyProps.getProperty("KEYPOD_PASS")
            }
        }
    }

    buildTypes {
        debug { applicationIdSuffix = ".zhcn.test" }
        release {
            // as in ctify: R8 strips reflection the YouTube extractor and Rhino need
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures { buildConfig = true }

    packaging {
        // the torrent engine's native library is ~15 MB per phone type: keep it compressed in the APK
        jniLibs { useLegacyPackaging = true }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/versions/**"
            excludes += "/META-INF/DEPENDENCIES"
            excludes += "/META-INF/LICENSE*"
            excludes += "/META-INF/NOTICE*"
        }
    }
}

kotlin { jvmToolchain(17) }

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.okhttp)
    implementation(libs.media3.hls)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.okhttp)
    implementation(libs.levyra.extractor)
    implementation(libs.work.runtime.ktx)
    implementation(libs.documentfile)
    implementation(libs.core.ktx)
    // BitTorrent for add-on torrent streams: the engine plus its native library for ARM phones
    implementation("org.libtorrent4j:libtorrent4j:2.1.0-39")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:2.1.0-39")
    implementation("org.libtorrent4j:libtorrent4j-android-arm:2.1.0-39")
    implementation(libs.coil)
    coreLibraryDesugaring(libs.desugar.jdk.libs.nio)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    // a real XmlPullParser for feed tests (android.jar only has stubs)
    testImplementation("net.sf.kxml:kxml2:2.3.0")
}
