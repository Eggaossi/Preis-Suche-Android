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
        // 1.0.28: nur 64-bit-ARM (alle aktuellen Handys) - ML Kit bringt sonst Bibliotheken fuer 4 Prozessoren mit (75 MB)
        ndk { abiFilters += listOf("arm64-v8a") }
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
    // Scan (1.0.27): Live-Kamera wie im Foto-Uebersetzer + ML Kit Text und Strichcode (offline, gebuendelt)
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    // 1.0.40 Beobachten: Pruefung im Hintergrund alle paar Stunden/Tage (wie Jobsuche)
    implementation("androidx.work:work-runtime-ktx:2.9.1")
}
