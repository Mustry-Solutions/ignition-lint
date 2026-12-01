pluginManagement {
  repositories {
    gradlePluginPortal()
    mavenCentral()
    maven { url = uri("https://nexus.inductiveautomation.com/repository/public") }
  }
}

dependencyResolutionManagement {
  repositories {
    mavenCentral()
    maven { url = uri("https://nexus.inductiveautomation.com/repository/public") }
  }
}

rootProject.name = "ignition-lint"

// Enable type-safe project accessors
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

val ignitionTarget = (settings.providers.gradleProperty("ignitionTarget").orNull) ?: "8.3"

include(":common", ":gateway", ":designer")
