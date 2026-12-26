import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Clé de signature : la même est indispensable pour publier une mise à jour (voir LISEZMOI.md).
val cle = Properties().apply {
    val f = file(System.getenv("MEDIASORT_CLE") ?: "../../signature/cle.properties")
    if (f.isFile) { f.inputStream().use(::load); setProperty("fichier", File(f.parentFile, "mediasort.jks").path) }
}

android {
    namespace = "fr.mediasort"
    compileSdk = 36
    defaultConfig {
        applicationId = "fr.mediasort.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 16
        versionName = "1.15"
        // les téléphones ; -PtelephoneVirtuel ajoute celui des essais
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") + if (project.hasProperty("telephoneVirtuel")) listOf("x86_64") else emptyList() }
    }
    signingConfigs {
        if (cle.isNotEmpty()) create("release") {
            storeFile = File(cle.getProperty("fichier"))
            storePassword = cle.getProperty("motdepasse")
            keyAlias = "mediasort"
            keyPassword = cle.getProperty("motdepasse")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "regles.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    androidResources { localeFilters += "fr"; noCompress += "traineddata" }
    // tables de chiffrement post-quantique amenées par PdfBox, inutiles pour lire un PDF
    packaging {
        resources { excludes += "org/bouncycastle/pqc/**" }
        jniLibs { useLegacyPackaging = true }       // bibliothèques compressées : téléchargement deux fois plus léger
    }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

// Les fichiers changent sur place (date, nom, tags) : une ligne doit se redessiner même si c'est toujours le même objet.
composeCompiler { featureFlags.add(org.jetbrains.kotlin.compose.compiler.gradle.ComposeFeatureFlag.StrongSkipping.disabled()) }

dependencies {
    implementation(project(":moteur"))
    val bom = platform("androidx.compose:compose-bom:2025.12.01")
    implementation(bom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.12.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")        // texte des PDF
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")   // texte des scans
}
