// Keep the module plugin's build-only dependencies separate from the Ignition SDK.
buildscript {
    dependencies {
        constraints {
            add("classpath", "com.google.guava:guava:33.8.0-jre")
            add("classpath", "commons-io:commons-io:2.18.0")
            add("classpath", "com.squareup.okio:okio:1.17.6")
            add("classpath", "org.apache.commons:commons-lang3:3.18.0")
        }
    }
}

plugins {
    id("io.ia.sdk.modl") version "0.5.0"
}

// Oldest supported Ignition 8.3 patch. Both modules declare it as their minimum and compile
// against it by default, so they cannot depend on APIs added in later 8.3.x releases.
val minIgnitionVersion by extra("8.3.9")
// CI also compiles and tests against newer 8.3.x SDKs: ./gradlew -PignitionSdkVersion=8.3.10 test
val sdkVersion by extra(providers.gradleProperty("ignitionSdkVersion").getOrElse(minIgnitionVersion))
// One version for both modules. They are released, installed and checked as a pair.
val moduleVersion = "0.6.0"
val jacksonVersion by extra("2.18.13")

group = "com.jg.ignition"
version = moduleVersion

allprojects {
    group = "com.jg.ignition"
    version = moduleVersion
}

ignitionModule {
    name.set("Ignition MCP")
    id.set("com.jg.ignition.mcp")
    fileName.set("ignition-mcp")
    moduleVersion.set("${project.version}")
    moduleDescription.set("Gateway-hosted MCP server for Ignition 8.3")
    requiredIgnitionVersion.set(minIgnitionVersion)

    projectScopes.putAll(
        mapOf(
            ":common" to "G",
            ":gateway" to "G"
        )
    )

    moduleDependencies.set(emptyMap())

    hooks.putAll(
        mapOf(
            "com.jg.ignition.mcp.gateway.IgnitionMcpGatewayHook" to "G"
        )
    )

    skipModlSigning.set(true)
}

// The SDK plugin does not otherwise invalidate this staging task when a project JAR changes.
// Without these inputs an incremental zipModule can silently package the previous implementation.
tasks.named("assembleModlStructure") {
    dependsOn(":common:jar", ":gateway:jar")
    inputs.files(
        project(":common").layout.buildDirectory.file("libs/common-$moduleVersion.jar"),
        project(":gateway").layout.buildDirectory.file("libs/gateway-$moduleVersion.jar")
    )
    doFirst { delete(layout.buildDirectory.dir("moduleContent")) }
}

subprojects {
    tasks.matching { it.name == "collectModlDependencies" }.configureEach {
        inputs.file(layout.buildDirectory.file("libs/${project.name}-$moduleVersion.jar"))
        doFirst { delete(layout.buildDirectory.dir("artifacts")) }
    }
}

val verifyModulePackage by tasks.registering {
    dependsOn("zipModule")
    val moduleFile = layout.buildDirectory.file("ignition-mcp.unsigned.modl")
    inputs.file(moduleFile)
    val projectJars = listOf("common", "gateway").map { name ->
        project(":$name").layout.buildDirectory.file("libs/$name-$moduleVersion.jar")
    }
    inputs.files(projectJars)
    doLast {
        java.util.zip.ZipFile(moduleFile.get().asFile).use { module ->
            projectJars.forEach { provider ->
                val jar = provider.get().asFile
                val projectName = jar.name.substringBefore('-')
                val stagedNames = module.entries().asSequence()
                    .map { it.name }.filter { it.startsWith("$projectName-") && it.endsWith(".jar") }.toList()
                check(stagedNames == listOf(jar.name)) {
                    "Module contains missing, duplicate or stale $projectName JARs: $stagedNames"
                }
                val entry = module.getEntry(jar.name)
                    ?: error("Module is missing current project JAR: ${jar.name}")
                check(module.getInputStream(entry).use { it.readBytes() }.contentEquals(jar.readBytes())) {
                    "Module contains a stale project JAR: ${jar.name}"
                }
            }
        }
    }
}

tasks.named("checksumModl") { dependsOn(verifyModulePackage) }

// Verify the resolved JARs and the descriptor that Ignition actually reads.
tasks.register("verifyJacksonArchives") {
    dependsOn(":zipModule", ":designer-assistant:zipModule")
    val archives = listOf(
        layout.buildDirectory.file("ignition-mcp.unsigned.modl"),
        project(":designer-assistant").layout.buildDirectory.file("ignition-designer-assistant.unsigned.modl")
    )
    val expected = listOf("annotations", "core", "databind").map { "jackson-$it-$jacksonVersion.jar" }
    inputs.files(archives)
    inputs.property("jacksonJars", expected)
    doLast {
        archives.forEach { archive ->
            java.util.zip.ZipFile(archive.get().asFile).use { module ->
                val jars = module.entries().asSequence().map { it.name }
                    .filter { it.startsWith("jackson-") && it.endsWith(".jar") }.sorted().toList()
                check(jars == expected) { "${module.name} has unexpected Jackson dependencies: $jars" }
                val xml = module.getInputStream(module.getEntry("module.xml")).bufferedReader().use { it.readText() }
                check(jars.all { xml.contains(">$it</jar>") }) { "${module.name} has a stale Jackson descriptor" }
            }
        }
    }
}
