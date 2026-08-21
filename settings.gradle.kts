pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "bom"

include("scanner-core", "resolver", "indexer")
