plugins {
  alias(libs.plugins.ignition.module)
  id("eclipse") // Added for better IDE support with Eclipse & VS Code
  id("com.diffplug.spotless") version "6.25.0"
}

// The Ignition line to build for: 8.3 (the default) or 2027. A 2027 gateway faults modules built
// for 8.x, so each line gets its own modl. 8.1 is a seam that does not compile.
val ignitionTarget = rootProject.findProperty("ignitionTarget")?.toString() ?: "8.3"

// The module id. A build for another publisher passes -PmoduleId=<id> or sets moduleId in
// gradle.properties. :common compiles it into ModuleInfo.MODULE_ID for the gateway and Designer.
val moduleId: String by
    extra(findProperty("moduleId")?.toString() ?: "org.ignitionlint.IgnitionLint")

// The linter's command name, which also names its release archives and its suppression comments.
// Releases up to 0.1.0 were published as `iglint`, later ones as `ignition-lint`. Archives passed
// with -PlinterArchiveDir come from this repository's own build, so they carry the current name.
// -PlinterName=<name> overrides it.
val formerLinterName =
    findProperty("linterArchiveDir") == null && libs.versions.linter.get() == "0.1.0"
val defaultLinterName = if (formerLinterName) "iglint" else "ignition-lint"
val linterName: String by extra(findProperty("linterName")?.toString() ?: defaultLinterName)

if (!Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+").matches(moduleId)) {
  throw GradleException(
      "moduleId '$moduleId' must be a dotted name such as org.example.IgnitionLint")
}

allprojects {
  apply(plugin = "com.diffplug.spotless")

  spotless {
    java {
      target("src/*/java/**/*.java")
      googleJavaFormat("1.15.0").aosp()
      removeUnusedImports()
      trimTrailingWhitespace()
      endWithNewline()
    }
    kotlinGradle {
      target("*.gradle.kts")
      ktfmt()
      trimTrailingWhitespace()
      endWithNewline()
    }
  }
  apply(plugin = "eclipse")
}

subprojects {
  apply(plugin = "jacoco")
  // 0.8.14 is the first JaCoCo that reads Java 25 class files (the 2027 target).
  extensions.configure<JacocoPluginExtension> { toolVersion = "0.8.14" }

  // Sources hold non-ASCII text (google-java-format turns \u escapes into the characters).
  tasks.withType<JavaCompile> { options.encoding = "UTF-8" }

  tasks.withType<Test> {
    useJUnitPlatform()
    finalizedBy(tasks.withType<JacocoReport>())
  }

  tasks.withType<JacocoReport> {
    dependsOn(tasks.withType<Test>())
    reports {
      xml.required.set(true)
      html.required.set(true)
    }
  }
}

if (version == Project.DEFAULT_VERSION) version = "0.0.0-SNAPSHOT"

// A build number that fits in a 32-bit integer: yyMMddHH. `yy` is the calendar year; `YY` would be
// the week-based year, which in the last days of December is already the next year.
val now = java.time.LocalDateTime.now()
val buildId = now.format(java.time.format.DateTimeFormatter.ofPattern("yyMMddHH")).toInt()

// The version of the nearest release tag (vX.Y.Z, as the release workflow builds them): the tag's
// version on the tagged commit, `-SNAPSHOT` after it or with local changes. A pre-release suffix
// (v0.2.0-rc.1) is dropped, since the module version is numeric. Without a tag, or without git,
// the `version` property.
fun getVersionFromGit(): String {
  val fallback = findProperty("version")?.toString() ?: "0.0.0-SNAPSHOT"
  return try {
    // v0.2.0-0-g55f50c9 on the tag, v0.2.0-rc.1-5-g55f50c9-dirty five commits after a pre-release
    val process =
        ProcessBuilder(
                "git",
                "describe",
                "--tags",
                "--long",
                "--dirty",
                "--match",
                "v[0-9]*.[0-9]*.[0-9]*")
            .directory(rootDir)
            .redirectErrorStream(true)
            .start()
    val describe = process.inputStream.bufferedReader().readText().trim()
    if (process.waitFor() != 0) return fallback
    val match =
        Regex("""v(\d+\.\d+\.\d+)(?:-[0-9A-Za-z.-]+?)?-(\d+)-g[0-9a-f]+(-dirty)?""")
            .matchEntire(describe) ?: return fallback
    val (tag, distance, dirty) = match.destructured
    if (distance == "0" && dirty.isEmpty()) tag else "$tag-SNAPSHOT"
  } catch (e: Exception) {
    fallback
  }
}

// Manual release builds use the version of the bundled CLI before its tag exists.
val baseVersion =
    providers
        .gradleProperty("snapshotVersion")
        .map { "$it-SNAPSHOT" }
        .getOrElse(getVersionFromGit())
val cleanVersion = baseVersion.replace("-SNAPSHOT", "")
val versionWithBuildId =
    if (baseVersion.endsWith("-SNAPSHOT")) {
      "$cleanVersion.$buildId-SNAPSHOT"
    } else {
      "$cleanVersion.$buildId"
    }

// Print version info for debugging
println("Ignition Lint Module Version: $versionWithBuildId (base: $baseVersion, build: $buildId)")

ignitionModule {
  name.set("Ignition Lint")
  fileName.set("Ignition-Lint.modl")
  id.set(moduleId)
  moduleVersion.set(versionWithBuildId)
  // The repository is MIT OR Apache-2.0; the gateway shows one license file at install.
  license.set("../../LICENSE-MIT")
  moduleDescription.set(
      "Lints Ignition projects with ignition-lint on the gateway and shows the findings where you work in the Designer: a Problems panel, marks in script editors and the Project Browser, go-to and auto-fix.")
  requiredIgnitionVersion.set(
      when (ignitionTarget) {
        "8.1" -> "8.1.44"
        "2027" -> "2027.2.0"
        else -> "8.3.3"
      })

  freeModule.set(true)

  projectScopes.putAll(mapOf(":common" to "GD", ":gateway" to "G", ":designer" to "D"))

  // Go-to in views uses Perspective's editors when Perspective is installed; gateways without it
  // still load the module.
  moduleDependencySpecs {
    register("com.inductiveautomation.perspective") {
      scope = "D"
      required = false
    }
  }

  hooks.putAll(
      mapOf(
          "org.ignitionlint.gateway.IgnitionLintGatewayHook" to "G",
          "org.ignitionlint.designer.IgnitionLintDesignerHook" to "D"))

  applyInductiveArtifactRepo.set(true)
  skipModlSigning.set(!findProperty("signModule").toString().toBoolean())
}

tasks.withType<io.ia.sdk.gradle.modl.task.Deploy>().configureEach {
  hostGateway.set(project.findProperty("hostGateway")?.toString() ?: "")
}

val deepClean by
    tasks.registering {
      dependsOn(allprojects.map { "${it.path}:clean" })
      description = "Executes clean tasks and remove node plugin caches."
      doLast { delete(file(".gradle")) }
    }
