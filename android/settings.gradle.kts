pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "LisaMx"

// Núcleo puro en Kotlin/JVM (sin Android): contratos, normalización, motor LSTM, decisión,
// encuadre y cliente de la API. Se prueba con `./gradlew :lisacore:test`, sin teléfono.
// También compila solo, sin Android SDK: `./gradlew -p lisacore test` (usa lisacore/settings.gradle.kts).
include(":lisacore")

// La app Android (Compose + CameraX + MediaPipe).
include(":app")
