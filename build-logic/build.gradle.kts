plugins {
  `kotlin-dsl`
}

// Compile the convention plugins with the library's JDK instead of whichever JDK runs
// Gradle, so Java and Kotlin targets agree on newer JDKs (Kotlin 2.5 stops at 26).
kotlin {
  jvmToolchain(17)
}

dependencies {
  // The plugins the convention scripts apply, at the catalog's versions.
  implementation(libs.kotlin.gradle.plugin)
  implementation(libs.kotlin.serialization.gradle.plugin)
  implementation(libs.dokka.gradle.plugin)
}
