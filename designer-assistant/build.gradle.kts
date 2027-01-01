plugins { java }

val designerSdkVersion = rootProject.extra["sdkVersion"].toString()
val minIgnitionVersion = rootProject.extra["minIgnitionVersion"].toString()
val localSdk = providers.gradleProperty("assistantSdkDir")
    .orElse(providers.systemProperty("user.home").map { "$it/.local/share/ignition-sdk/$designerSdkVersion" })

java { toolchain.languageVersion.set(JavaLanguageVersion.of(17)) }

sourceSets.main { java.srcDir(rootProject.file("designer-rpc/src/main/java")) }

dependencies {
    val sdk = file(localSdk.get())
    if (sdk.resolve("core/designer/designer-$designerSdkVersion.jar").isFile) {
        compileOnly(fileTree(sdk.resolve("core")) {
            include("designer/*.jar", "client/*.jar", "common/*.jar")
        })
    } else {
        compileOnly("com.inductiveautomation.ignitionsdk:designer-api:$designerSdkVersion")
        compileOnly("com.inductiveautomation.ignitionsdk:ignition-common:$designerSdkVersion")
    }
    implementation("com.fasterxml.jackson.core:jackson-databind:${rootProject.extra["jacksonVersion"]}")
    testImplementation("org.junit.jupiter:junit-jupiter-api:5.11.4")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.11.4")
}

tasks.test { useJUnitPlatform() }

tasks.processResources {
    inputs.property("moduleVersion", project.version.toString())
    filesMatching("designer-assistant-version.properties") {
        expand("moduleVersion" to project.version.toString())
    }
}

val descriptorValues = mapOf(
    "version" to version.toString(),
    "minIgnition" to minIgnitionVersion,
    "jacksonVersion" to rootProject.extra["jacksonVersion"].toString()
)
val moduleDescriptor by tasks.registering(Copy::class) {
    inputs.properties(descriptorValues)
    from("module.xml")
    into(layout.buildDirectory.dir("descriptor"))
    expand(descriptorValues)
}

val zipModule by tasks.registering(Zip::class) {
    dependsOn(moduleDescriptor, tasks.jar)
    from(moduleDescriptor)
    from(tasks.jar)
    from(configurations.runtimeClasspath)
    archiveFileName.set("ignition-designer-assistant.unsigned.modl")
    destinationDirectory.set(layout.buildDirectory)
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    duplicatesStrategy = DuplicatesStrategy.FAIL
}

tasks.assemble { dependsOn(zipModule) }
