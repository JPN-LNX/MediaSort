pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories {
    google(); mavenCentral()
    maven("https://jitpack.io") { content { includeGroup("cz.adaptech.tesseract4android") } }       // Tesseract, publié seulement là
} }
rootProject.name = "mediasort-android"
include(":app", ":moteur")
