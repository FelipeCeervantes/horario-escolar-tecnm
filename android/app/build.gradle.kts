import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Push: se activa solo cuando app/google-services.json existe (se descarga de la consola de Firebase).
if (file("google-services.json").exists()) apply(plugin = "com.google.gms.google-services")

// Llave de firma de la versión para publicar: android/keystore.properties + el .jks que nombra.
// Son secretos: no se comparten ni se suben a ningún lado, pero SÍ se respaldan (sin ellos no se puede actualizar la app).
val firma = rootProject.file("keystore.properties").takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }

android {
    namespace = "mx.tecnm.tlajomulco.horario"
    compileSdk = 36

    defaultConfig {
        applicationId = "mx.tecnm.tlajomulco.horario"
        minSdk = 26
        targetSdk = 36             // Google Play exige Android 16 (API 36) a las apps nuevas desde el 31 de agosto de 2026
        versionCode = 5            // subir en 1 en cada versión que se publique
        versionName = "1.2.1"
    }

    signingConfigs {
        if (firma != null) create("release") {
            storeFile = rootProject.file(firma.getProperty("storeFile"))
            storePassword = firma.getProperty("storePassword")
            keyAlias = firma.getProperty("keyAlias")
            keyPassword = firma.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            // ponytail: sin R8 (minificar); el APK pesa ~18 MB. Activarlo cuando se pueda probar la versión final en varios teléfonos.
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    // Escáner de hojas para entregar tareas de TecTlajo (recorta y endereza; lo instala Google Play services).
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0-beta1")
    // Lector de QR de Google Play Services: no pide permiso de cámara ni hace falta dibujar la vista.
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-messaging")
}
