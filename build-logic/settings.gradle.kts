// Build conventions shared by every module of the library, as precompiled script plugins.
plugins {
  // Lets Gradle download the JDK 17 toolchain when it is not installed.
  id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
  repositories {
    gradlePluginPortal()
    mavenCentral()
  }
  versionCatalogs {
    // The same catalog the library uses, so plugin versions stay in one place.
    create("libs") { from(files("../gradle/libs.versions.toml")) }
  }
}

rootProject.name = "build-logic"
