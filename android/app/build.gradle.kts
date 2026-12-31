// build.gradle.kts (módulo :app) — Bóveda Android
import java.util.Properties
import java.io.FileInputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Credenciales de firma de release (NO versionadas), leídas desde android/key.properties
val keystoreProperties = Properties().apply {
    val f = rootProject.file("key.properties")
    if (f.exists()) load(FileInputStream(f))
}
val hasReleaseKeystore = keystoreProperties.getProperty("storeFile") != null

android {
    namespace = "com.appparejas"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.boveda.app.apk"
        minSdk = 26
        targetSdk = 37
        versionCode = 41
        versionName = "0.31.0"
    }

    buildFeatures { compose = true; buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    signingConfigs {
        create("release") {
            if (hasReleaseKeystore) {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    // URL del backend por build: debug → emulador (HTTP a 10.0.2.2, permitido por
    // network_security_config); release → dominio público HTTPS (cambialo por el tuyo).
    buildTypes {
        getByName("debug") {
            isMinifyEnabled = false
            buildConfigField("String", "BASE_URL", "\"https://parejas.duckdns.org\"") // TEMPORAL: debug contra la nube (volver a http://10.0.2.2:3000 para backend local)
        }
        getByName("release") {
            // R8 activado (aviso de Play: ofuscación al 0 %). Las reglas de keep para Credential
            // Manager, Google ID y BouncyCastle están en proguard-rules.pro. El .aab lleva dentro
            // el mapping de desofuscación y Play Console lo usa solo para los informes de errores.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Símbolos de las librerías nativas que traen las dependencias, dentro del .aab:
            // Play Console los usa para leer los fallos nativos (quita el aviso de «debug symbols»).
            ndk { debugSymbolLevel = "SYMBOL_TABLE" }
            // Firma de RELEASE con keystore propio (para Google Play). Si no existe key.properties,
            // cae a la clave de debug para poder instalar en un teléfono durante el desarrollo.
            signingConfig = if (hasReleaseKeystore)
                signingConfigs.getByName("release")
            else
                signingConfigs.getByName("debug")
            // Dominio público HTTPS del backend. Cambialo por el tuyo si usás otro.
            buildConfigField("String", "BASE_URL", "\"https://parejas.duckdns.org\"")
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.06.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("com.google.android.play:app-update:2.1.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.security:security-crypto:1.1.0") // EncryptedSharedPreferences
    implementation("org.bouncycastle:bcprov-jdk18on:1.84")          // X25519 (E2EE)
    implementation("androidx.biometric:biometric:1.1.0")              // desbloqueo Face/huella
    implementation("androidx.fragment:fragment-ktx:1.8.9")            // FragmentActivity (BiometricPrompt)
    // SSO Google (Credential Manager) — Web Client ID ya configurado, ver docs/SSO.md
    implementation("androidx.credentials:credentials:1.6.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.6.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.2.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.google.zxing:core:3.5.3")                    // dibujar el QR de la invitación
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
