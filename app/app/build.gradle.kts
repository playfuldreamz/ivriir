import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing material lives outside the repo: the keystore at C:/Users/obose/ivriir-keys and
// the passphrase in the DPAPI credential vault (utility/credential-vault). local.properties is
// gitignored, so no secret is ever committed - see INSTALL.md for how to rebuild a release.
val signingProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingProp(key: String): String? =
    (signingProps.getProperty(key) ?: System.getenv(key))?.takeIf { it.isNotBlank() }

android {
    namespace = "com.ivriir.tv"
    compileSdk = 35

    // Incremental state is kept out of the repo. The workspace used to live in OneDrive, whose
    // sync locked files mid-build and corrupted Gradle state ("Accessing unreadable inputs or
    // outputs"); the redirect stays because a clean out-of-tree build dir is still the safest
    // layout.
    layout.buildDirectory.set(file("C:/Users/obose/ivriir-build/app"))

    defaultConfig {
        applicationId = "com.ivriir.tv"
        minSdk = 23
        targetSdk = 35
        versionCode = 5
        versionName = "0.2.2-tvpass"
    }

    signingConfigs {
        create("release") {
            val storePath = signingProp("IVRIIR_KEYSTORE")
            if (storePath != null) {
                storeFile = file(storePath)
                storePassword = signingProp("IVRIIR_KEYSTORE_PASS")
                keyAlias = signingProp("IVRIIR_KEY_ALIAS") ?: "ivriir"
                keyPassword = signingProp("IVRIIR_KEYSTORE_PASS")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Sign only when the material is present, so CI without the key still builds.
            signingConfig = if (signingProp("IVRIIR_KEYSTORE") != null) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(project(":mintcore"))
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.tv:tv-material:1.0.0")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")

    // Native playback (no external app, no WebView): Media3 renders inside our activity.
    val media3 = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    // OkHttp transport for segment fetches: gives us connection-pool tuning, fast
    // fallback off dead routes, HTTP/2 pings and per-call timing (ConnectionPool /
    // EventListener are impossible with DefaultHttpDataSource's HttpURLConnection).
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    // Local swap cache: SimpleCache + CacheDataSource so a prefetched segment is an exact cache HIT
    // for the incoming player instead of a re-fetch. SwapCache is the only writer.
    implementation("androidx.media3:media3-datasource:$media3")
    // SimpleCache's DatabaseProvider lives here.
    implementation("androidx.media3:media3-database:$media3")

    debugImplementation("androidx.compose.ui:ui-tooling")

    // Offline unit tests for the pure playback policy (quality rescue thresholds, one-shot
    // latches). Kept JVM-only so `testReleaseUnitTest` needs no device.
    testImplementation("junit:junit:4.13.2")
}
