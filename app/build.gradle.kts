plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Build-Nummer kommt von GitHub Actions (-PbuildNr=<run_number>), lokal 1
val buildNr = (project.findProperty("buildNr") as String?)?.toIntOrNull() ?: 1

android {
    namespace = "de.ossi.preissuche"
    compileSdk = 35

    defaultConfig {
        applicationId = "de.ossi.preissuche"
        minSdk = 29
        targetSdk = 35
        versionCode = buildNr
        versionName = "1.0.$buildNr"
    }

    // Feste Signatur (Keystore im Repo), damit Updates ueber die alte Version gehen
    signingConfigs {
        create("release") {
            storeFile = file("preissuche.jks")
            storePassword = "01QhKNF4WoIX6v91ZGmw"
            keyAlias = "preissuche"
            keyPassword = "01QhKNF4WoIX6v91ZGmw"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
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
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.core:core:1.13.1")
}
