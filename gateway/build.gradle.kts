import java.security.MessageDigest

plugins { `java-library` }

val ignitionTarget = rootProject.findProperty("ignitionTarget")?.toString() ?: "8.3"
val sdkVersion = if (ignitionTarget == "8.1") "8.1.44" else libs.versions.ignition.sdk.get()

java { toolchain { languageVersion.set(JavaLanguageVersion.of(17)) } }

sourceSets.main { java.srcDir(if (ignitionTarget == "8.1") "src/v81/java" else "src/v83/java") }

// The linter's release archive for every gateway platform. The gateway jar carries them as they
// are and unpacks the one for its own platform at startup (LinterInstaller); the Designer jar
// carries none.
val linterVersion = libs.versions.iglint.get()
val linterArchives =
    listOf(
        "iglint-linux-x64.tar.gz",
        "iglint-linux-arm64.tar.gz",
        "iglint-macos.tar.gz",
        "iglint-windows-x64.zip",
    )
val linterReleaseUrl =
    "https://github.com/Mustry-Solutions/iglint/releases/download/v$linterVersion"

dependencies {
  // Common interfaces (shared between scopes)
  api(projects.common)

  compileOnly("com.inductiveautomation.ignitionsdk:ignition-common:$sdkVersion")
  compileOnly("com.inductiveautomation.ignitionsdk:gateway-api:$sdkVersion")

  compileOnly(libs.slf4j.api)

  testImplementation(platform(libs.junit.bom))
  testImplementation(libs.junit.jupiter)
  testImplementation(libs.mockito.core)
  testImplementation(libs.mockito.junit.jupiter)
  // compileOnly deps don't reach the test classpath
  testImplementation("com.inductiveautomation.ignitionsdk:ignition-common:$sdkVersion")
  testImplementation("com.inductiveautomation.ignitionsdk:gateway-api:$sdkVersion")
  testImplementation(libs.slf4j.api)
}

val linterChecksums = file("linter/iglint-$linterVersion.sha256")
val linterResources = layout.buildDirectory.dir("generated-resources/linter")
// Downloads are kept per version in the Gradle user home, so clean builds do not fetch again.
val linterDownloads = gradle.gradleUserHomeDir.resolve("caches/ignition-lint/iglint/$linterVersion")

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
            linterResources.get().dir("dev/bwdesigngroup/lint/gateway/linter").asFile.apply {
              deleteRecursively()
              mkdirs()
            }
        linterDownloads.mkdirs()
        linterArchives.forEach { name ->
          val want =
              expected[name] ?: throw GradleException("$linterChecksums has no entry for $name")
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
        target.resolve("linter.properties").writeText("version=$linterVersion\n")
      }
    }

sourceSets.main { resources.srcDir(linterResources) }

tasks.named("processResources") { dependsOn(bundleLinter) }
