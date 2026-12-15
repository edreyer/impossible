// Toolchain, API checks, publishing, group and version for a JVM-only module of the library,
// such as a framework adapter. Shares its values with impossible.kotlin-library through
// ImpossibleBuild. A module applies this plugin, sets its description and adds its dependencies.

import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.ReturnValueCheckerMode
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

plugins {
  kotlin("jvm")
  id("impossible.publishing")
}

group = ImpossibleBuild.GROUP
version = ImpossibleBuild.VERSION

repositories {
  mavenCentral()
}

kotlin {
  explicitApi()
  @OptIn(ExperimentalAbiValidation::class)
  abiValidation()
  // Compiling and testing with JDK 17 emits Java 17 bytecode and runs the tests on that floor.
  jvmToolchain(ImpossibleBuild.JVM_TOOLCHAIN)
  // Every operation returns a new value, so a dropped result is a bug. Full mode marks the
  // library's functions as must-use in its metadata: consumers on Kotlin 2.5 or later get a
  // warning when they ignore one (2.4 consumers see no change). Tests call factories inside
  // assertFails and similar, so they keep the default checks.
  @OptIn(ExperimentalKotlinGradlePluginApi::class)
  returnValueCheckerMode = ReturnValueCheckerMode.Full
  @OptIn(ExperimentalKotlinGradlePluginApi::class)
  returnValueCheckerModeForTests = ReturnValueCheckerMode.Check
}

java {
  withSourcesJar()
}

// The Kotlin JVM plugin creates no publication of its own, unlike the multiplatform one.
publishing {
  publications.register<MavenPublication>("maven") {
    from(components["java"])
  }
}

dependencies {
  "testImplementation"(kotlin("test"))
}

tasks.named<Test>("test") {
  useJUnitPlatform()
}

// `./gradlew allTests`, which CI runs, covers this module too, as it does the multiplatform ones.
tasks.register("allTests") {
  group = "verification"
  description = "Runs the tests of this JVM module."
  dependsOn("test")
}
