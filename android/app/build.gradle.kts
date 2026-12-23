import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Valores locales que NO van a Git (android/local.properties):
//   lisa.googleServerClientId=XXXX.apps.googleusercontent.com   (ID de cliente WEB del proyecto lisa-mx)
//   lisa.apiBaseUrl=https://lisa.iscit.com.mx                    (opcional)
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun localOrGradle(key: String, default: String = ""): String =
    (localProps.getProperty(key) ?: providers.gradleProperty(key).orNull ?: default).trim()

// Los contratos se leen de la carpeta compartida con iOS (../../contracts). Nunca se copian a mano.
val contractsDir = rootProject.projectDir.parentFile.resolve("contracts")
val generatedAssets = layout.buildDirectory.dir("generated/lisaAssets")
val copyContracts by tasks.registering(Copy::class) {
    from(contractsDir) { include("*.json"); exclude("*.schema.json") }
    into(generatedAssets.map { it.dir("contracts") })
}

android {
    namespace = "mx.com.iscit.lisamx"
    compileSdk = 36

    defaultConfig {
        // Provisional (ver docs/android_arranque.md §3): confirmar antes de publicar en Google Play.
        applicationId = "mx.com.iscit.lisamx"
        minSdk = 26
        targetSdk = 36
        // Súbelo en cada versión que mandes a Google Play (Play rechaza un versionCode repetido).
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("String", "API_BASE_URL", "\"${localOrGradle("lisa.apiBaseUrl", "https://lisa.iscit.com.mx")}\"")
        buildConfigField("String", "GOOGLE_SERVER_CLIENT_ID", "\"${localOrGradle("lisa.googleServerClientId")}\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Firma de publicación (llave de subida de Google Play). Solo en local.properties, nunca en Git:
    //   lisa.release.storeFile=/ruta/fuera/del/repo/lisa-upload.jks
    //   lisa.release.storePassword=…   lisa.release.keyAlias=upload   lisa.release.keyPassword=…
    val releaseStore = localOrGradle("lisa.release.storeFile")
    signingConfigs {
        if (releaseStore.isNotEmpty()) create("release") {
            storeFile = file(releaseStore)
            storePassword = localOrGradle("lisa.release.storePassword")
            keyAlias = localOrGradle("lisa.release.keyAlias", "upload")
            keyPassword = localOrGradle("lisa.release.keyPassword")
        }
    }

    buildTypes {
        release {
            signingConfigs.findByName("release")?.let { signingConfig = it }
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // MediaPipe abre el .task desde assets: sin comprimir. Los pesos tampoco se comprimen.
    androidResources {
        noCompress += listOf("task", "bin")
    }

    sourceSets["main"].assets.srcDir(generatedAssets)
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

tasks.named("preBuild") { dependsOn(copyContracts) }

// Una versión de publicación sin modelos abriría en modo simulado: se detiene antes de empaquetar.
val checkReleaseModels by tasks.registering {
    val modelDir = layout.projectDirectory.dir("src/main/assets/model")
    doLast {
        val need = listOf("holistic_landmarker.task", "lstm_64_128_v2norm.weights.bin", "lstm_64_128_v2norm.weights.json")
        val missing = need.filterNot { modelDir.file(it).asFile.isFile }
        if (missing.isNotEmpty()) throw GradleException(
            "Faltan modelos en app/src/main/assets/model: ${missing.joinToString()}. Corre: bash android/scripts/copy_models.sh")
    }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(checkReleaseModels) }

dependencies {
    implementation(project(":lisacore"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.mediapipe.tasks.vision)

    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play)
    implementation(libs.googleid)
    implementation(libs.androidx.browser)
    implementation(libs.play.billing)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
}
