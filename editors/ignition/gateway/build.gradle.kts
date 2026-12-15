import java.security.MessageDigest

plugins { `java-library` }

val ignitionTarget = rootProject.findProperty("ignitionTarget")?.toString() ?: "8.3"
val sdkVersion =
    when (ignitionTarget) {
      "8.1" -> "8.1.44"
      "2027" -> libs.versions.ignition.sdk2027.get()
      else -> libs.versions.ignition.sdk.get()
    }

// Ignition 2027 runs on Java 25 and its SDK jars are Java 25 class files.
java {
  toolchain {
    languageVersion.set(JavaLanguageVersion.of(if (ignitionTarget == "2027") 25 else 17))
  }
}

sourceSets.main { java.srcDir(if (ignitionTarget == "8.1") "src/v81/java" else "src/v83/java") }

// The linter's release archive for every gateway platform. The gateway jar carries them as they
// are and unpacks the one for its own platform at startup (LinterInstaller); the Designer jar
// carries none.
val linterVersion = libs.versions.linter.get()
val linterName = rootProject.extra["linterName"].toString()
val linterArchives =
    listOf(
        "$linterName-linux-x64.tar.gz",
        "$linterName-linux-arm64.tar.gz",
        "$linterName-macos.tar.gz",
        "$linterName-windows-x64.zip",
    )
val linterReleaseUrl =
    "https://github.com/Mustry-Solutions/ignition-lint/releases/download/v$linterVersion"

// -PlinterArchiveDir=<dir> bundles the archives in <dir>, checked against the SHA256SUMS next to
// them, instead of downloading the pinned release. The release workflow passes the archives it
// built from the same commit.
val linterArchiveDir = rootProject.findProperty("linterArchiveDir")?.toString()?.let { file(it) }
// The version the gateway unpacks the linter under (data/var/<module id>/bin/<version>/). Local
// archives get a hash of their SHA256SUMS appended, so a gateway never reuses a binary it unpacked
// from different archives; -PlinterVersion=<v> (a release build) names the version exactly.
val linterVersionOverride = rootProject.findProperty("linterVersion")?.toString()

dependencies {
  // Common interfaces (shared between scopes)
  api(projects.common)

  compileOnly("com.inductiveautomation.ignitionsdk:ignition-common:$sdkVersion")
  compileOnly("com.inductiveautomation.ignitionsdk:gateway-api:$sdkVersion")

  compileOnly(libs.slf4j.api)

  testImplementation(platform(libs.junit.bom))
  testImplementation(libs.junit.jupiter)
  testRuntimeOnly(libs.junit.platform.launcher)
  testImplementation(libs.mockito.core)
  testImplementation(libs.mockito.junit.jupiter)
  // compileOnly deps don't reach the test classpath
  testImplementation("com.inductiveautomation.ignitionsdk:ignition-common:$sdkVersion")
  testImplementation("com.inductiveautomation.ignitionsdk:gateway-api:$sdkVersion")
  testImplementation(libs.slf4j.api)
}

val linterChecksums =
    linterArchiveDir?.resolve("SHA256SUMS") ?: file("linter/$linterName-$linterVersion.sha256")
val linterResources = layout.buildDirectory.dir("generated-resources/linter")
// Downloads are kept per version in the Gradle user home, so clean builds do not fetch again.
val linterDownloads =
    gradle.gradleUserHomeDir.resolve("caches/ignition-lint/$linterName/$linterVersion")

fun sha256(file: File): String =
    MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") {
      "%02x".format(it)
    }

val bundleLinter by
    tasks.registering {
      group = "Ignition Module"
      description = "Downloads and verifies the linter release archives for the gateway jar."
      inputs.file(linterChecksums)
      inputs.property("version", linterVersion)
      inputs.property("ignitionTarget", ignitionTarget)
      inputs.property("archiveDir", linterArchiveDir?.absolutePath ?: "")
      inputs.property("versionOverride", linterVersionOverride ?: "")
      outputs.dir(linterResources)
      doLast {
        val expected =
            linterChecksums
                .readLines()
                .filter { it.isNotBlank() }
                .associate { line ->
                  val (sum, name) = line.trim().split(Regex("\\s+\\*?"), limit = 2)
                  name to sum.lowercase()
                }
        val target =
            linterResources.get().dir("org/ignitionlint/gateway/linter").asFile.apply {
              deleteRecursively()
              mkdirs()
            }
        linterDownloads.mkdirs()
        linterArchives.forEach { name ->
          val want =
              expected[name] ?: throw GradleException("$linterChecksums has no entry for $name")
          if (linterArchiveDir != null) {
            val local = linterArchiveDir.resolve(name)
            if (!local.isFile) throw GradleException("$linterArchiveDir has no $name")
            val actual = sha256(local)
            if (actual != want) throw GradleException("$name: SHA-256 $actual does not match $want")
            local.copyTo(target.resolve(name), overwrite = true)
            return@forEach
          }
          val cached = linterDownloads.resolve(name)
          if (!cached.isFile || sha256(cached) != want) {
            logger.lifecycle("Downloading $linterReleaseUrl/$name")
            val partial = linterDownloads.resolve("$name.part")
            uri("$linterReleaseUrl/$name").toURL().openStream().use { input ->
              partial.outputStream().use { input.copyTo(it) }
            }
            val actual = sha256(partial)
            if (actual != want) {
              partial.delete()
              throw GradleException("$name: SHA-256 $actual does not match $want")
            }
            partial.renameTo(cached)
          }
          cached.copyTo(target.resolve(name), overwrite = true)
        }
        val bundledVersion =
            linterVersionOverride
                ?: if (linterArchiveDir == null) linterVersion
                else "$linterVersion+${sha256(linterChecksums).take(12)}"
        target
            .resolve("linter.properties")
            .writeText("version=$bundledVersion\nignitionTarget=$ignitionTarget\n")
      }
    }

sourceSets.main { resources.srcDir(linterResources) }

tasks.named("processResources") { dependsOn(bundleLinter) }
