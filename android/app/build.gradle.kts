import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Version aus dem Release-Workflow: -PappVersion=X.Y.Z -PappVersionCode=NNNNN
val appVersion: String = (project.findProperty("appVersion") as String?) ?: "0.1.0-dev"
val appVersionCode: Int = (project.findProperty("appVersionCode") as String?)?.toInt() ?: 1

// Signatur kommt aus Umgebungsvariablen (CI) oder aus der lokalen, nicht committeten Datei keystore.properties.
val localProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(env: String, prop: String): String? = System.getenv(env) ?: localProps.getProperty(prop)

android {
    namespace = "de.ckbaxter.einkaufsliste"
    // Nur zum Kompilieren (verlangen die Bibliotheken). minSdk und targetSdk bleiben davon unberührt.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "de.ckbaxter.einkaufsliste"
        minSdk = 36
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersion
    }

    signingConfigs {
        create("release") {
            val storePath = signingValue("ANDROID_KEYSTORE_FILE", "storeFile")
            if (storePath != null) {
                storeFile = file(storePath)
                storePassword = signingValue("ANDROID_KEYSTORE_PASSWORD", "storePassword")
                keyAlias = signingValue("ANDROID_KEY_ALIAS", "keyAlias")
                keyPassword = signingValue("ANDROID_KEY_PASSWORD", "keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            buildConfigField("boolean", "ALLOW_HTTP", "false")
            if (signingValue("ANDROID_KEYSTORE_FILE", "storeFile") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            buildConfigField("boolean", "ALLOW_HTTP", "false")
        }
        // Wie release, aber für den Durchlauf im Emulator (scripts/android_e2e.py): darf den Testserver auf dem
        // Rechner (10.0.2.2) ohne HTTPS ansprechen und hat eine eigene App-ID. Wird nie veröffentlicht.
        create("e2e") {
            initWith(getByName("release"))
            applicationIdSuffix = ".e2e"
            matchingFallbacks += "release"
            buildConfigField("boolean", "ALLOW_HTTP", "true")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = false
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)

    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}
