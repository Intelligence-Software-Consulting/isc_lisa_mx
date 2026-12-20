// Permite compilar y probar el núcleo SOLO, sin Android SDK: `../gradlew -p . test` desde esta carpeta
// o `./gradlew -p lisacore test` desde android/. Dentro del proyecto completo este archivo se ignora.
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories { mavenCentral() }
    versionCatalogs {
        create("libs") { from(files("../gradle/libs.versions.toml")) }
    }
}

rootProject.name = "lisacore"
