import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Same release signing material as :app (local.properties, gitignored) so the signature
// permission com.ivriir.tv.MINT is granted to the main app on the TV.
val signingProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingProp(key: String): String? =
    (signingProps.getProperty(key) ?: System.getenv(key))?.takeIf { it.isNotBlank() }

android {
    namespace = "com.ivriir.tv.mint"
    compileSdk = 35
    layout.buildDirectory.set(file("C:/Users/obose/ivriir-build/mintworker"))

    defaultConfig {
        applicationId = "com.ivriir.tv.mint"
        minSdk = 23
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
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
            signingConfig = if (signingProp("IVRIIR_KEYSTORE") != null) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":mintcore"))
}
