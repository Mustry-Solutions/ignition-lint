plugins { `java-library` }

val ignitionTarget = rootProject.findProperty("ignitionTarget")?.toString() ?: "8.3"
val sdkVersion = if (ignitionTarget == "8.1") "8.1.44" else libs.versions.ignition.sdk.get()

java { toolchain { languageVersion.set(JavaLanguageVersion.of(17)) } }

sourceSets.main { java.srcDir(if (ignitionTarget == "8.1") "src/v81/java" else "src/v83/java") }

dependencies {
  // Common interfaces (shared between scopes)
  api(projects.common)

  compileOnly("com.inductiveautomation.ignitionsdk:ignition-common:$sdkVersion")
  compileOnly("com.inductiveautomation.ignitionsdk:client-api:$sdkVersion")
  compileOnly("com.inductiveautomation.ignitionsdk:designer-api:$sdkVersion")
  // Go-to in views opens Perspective's own editors (an optional module dependency: the
  // Perspective classes are only touched when the module is installed).
  compileOnly("com.inductiveautomation.ignitionsdk:perspective-common:$sdkVersion")
  compileOnly("com.inductiveautomation.ignitionsdk:perspective-designer:$sdkVersion")

  compileOnly(libs.slf4j.api)

  testImplementation(platform(libs.junit.bom))
  testImplementation(libs.junit.jupiter)
  testImplementation(libs.mockito.core)
  testImplementation(libs.mockito.junit.jupiter)
  // compileOnly deps don't reach the test classpath
  testImplementation("com.inductiveautomation.ignitionsdk:ignition-common:$sdkVersion")
  testImplementation("com.inductiveautomation.ignitionsdk:client-api:$sdkVersion")
  testImplementation("com.inductiveautomation.ignitionsdk:designer-api:$sdkVersion")
  testImplementation(libs.slf4j.api)
}
