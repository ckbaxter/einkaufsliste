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
        minSdk = 31
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersion
    }

    // Zwei Apps aus demselben Code: „server“ ist die bestehende App, „solo“ kommt ohne Server aus.
    // An „server“ hängen die installierten Apps: Kennung und Name dürfen sich nie ändern.
    flavorDimensions += "betrieb"
    productFlavors {
        create("server") {
            dimension = "betrieb"
            isDefault = true
        }
        create("solo") {
            dimension = "betrieb"
            applicationIdSuffix = ".solo"
        }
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
            if (signingValue("ANDROID_KEYSTORE_FILE", "storeFile") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // minSdk liegt unter targetSdk: Die CI bricht ab, wenn ein Aufruf erst auf einem neueren Android vorhanden ist.
    lint {
        checkOnly += "NewApi"
        abortOnError = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = false
    }
}

/** Legt eine Datei aus dem Repository als Asset in die App. */
abstract class CopyAsset : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val source: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val file = source.get().asFile
        file.copyTo(outputDir.file(file.name).get().asFile, overwrite = true)
    }
}

// Daraus zeigt die App die Neuerungen nach einem Update und unter „Was ist neu?“
val copyChangelog = tasks.register<CopyAsset>("copyChangelog") {
    source.set(rootProject.layout.projectDirectory.file("CHANGELOG.md"))
}

// Ohne Server legt die App die Standardkategorien selbst an. Es sind dieselben wie am Server.
val copyCategories = tasks.register<CopyAsset>("copyCategories") {
    source.set(rootProject.layout.projectDirectory.file("../app/einkaufsliste/default_categories.json"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyChangelog, CopyAsset::outputDir)
        if (variant.flavorName == "solo") {
            variant.sources.assets?.addGeneratedSourceDirectory(copyCategories, CopyAsset::outputDir)
        }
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
