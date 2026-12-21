plugins {
    `java-library`
}

group = "com.dsbot.accounts"
version = providers.gradleProperty("agentVersion")
    .orElse(providers.gradleProperty("microbot.version"))
    .orElse("2.6.77").get()

tasks.withType<JavaCompile>().configureEach {
    options.release.set(11)
    options.encoding = "UTF-8"
}

dependencies {
    implementation("org.ow2.asm:asm:9.8")
    implementation("org.ow2.asm:asm-tree:9.8")
    testImplementation("junit:junit:4.12")
    testImplementation("ch.qos.logback:logback-classic:1.2.9") {
        exclude(group = "org.slf4j", module = "slf4j-api")
    }
    testImplementation("org.slf4j:slf4j-api:1.7.25")
}

// Keep build-time relocation tooling outside both the agent and the client's class path.
val packager = sourceSets.create("packager")
dependencies {
    add(packager.implementationConfigurationName, "org.ow2.asm:asm:9.8")
    add(packager.implementationConfigurationName, "org.ow2.asm:asm-commons:9.8")
}

val relocatedClasses = layout.buildDirectory.dir("relocated-agent")
val relocateAgent = tasks.register<JavaExec>("relocateAgent") {
    group = "build"
    description = "Relocate ASM into the accounts agent's private namespace"
    dependsOn(tasks.classes, tasks.named(packager.classesTaskName))
    classpath = packager.runtimeClasspath
    mainClass.set("com.dsbot.accounts.packager.RelocateAgent")
    inputs.files(sourceSets.main.get().output.classesDirs, configurations.runtimeClasspath)
    outputs.dir(relocatedClasses)
    doFirst {
        delete(relocatedClasses)
        args = listOf(relocatedClasses.get().asFile.absolutePath) +
            sourceSets.main.get().output.classesDirs.files.map { it.absolutePath } +
            configurations.runtimeClasspath.get().files.map { it.absolutePath }
    }
}

val agentJar = tasks.register<Jar>("agentJar") {
    group = "build"
    description = "Build the self-contained startup-only accounts agent"
    dependsOn(relocateAgent)
    from(relocatedClasses)
    from(sourceSets.main.get().output.resourcesDir)
    archiveBaseName.set("accounts-agent")
    archiveVersion.set(project.version.toString())
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    manifest {
        attributes["Premain-Class"] = "com.dsbot.accounts.AccountsAgent"
        attributes["Can-Redefine-Classes"] = "false"
        attributes["Can-Retransform-Classes"] = "false"
    }
}

// `jar` is a compatibility alias: never publish the non-self-contained ordinary Java jar.
tasks.jar {
    enabled = false
    dependsOn(agentJar)
}
tasks.assemble { dependsOn(agentJar) }

tasks.test {
    useJUnit()
    dependsOn(agentJar)
    // Standalone builds do not require a client checkout. The parent build still checks
    // the real compiled upstream class, and standalone users can supply one explicitly.
    val clientProject = rootProject.findProject(":client")
    val clientClass = providers.gradleProperty("accounts.clientClass").map { file(it) }
        .orElse(provider {
            clientProject?.layout?.buildDirectory?.file(
                "classes/java/main/net/runelite/client/RuneLite.class")?.get()?.asFile
        })
    if (clientProject != null && !providers.gradleProperty("accounts.clientClass").isPresent) {
        dependsOn(":client:compileJava")
    }
    inputs.files(clientClass).withPropertyName("clientClass").optional()
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        val arguments = mutableListOf(
            "-Daccounts.agentJar=" + agentJar.get().archiveFile.get().asFile.absolutePath,
            "-Daccounts.testClasses=" + sourceSets.test.get().output.classesDirs.asPath
        )
        arguments.add("-Daccounts.loggingClasspath=" + configurations.testRuntimeClasspath.get().files
            .filter { it.name.startsWith("logback-") || it.name.startsWith("slf4j-api-") }
            .joinToString(File.pathSeparator))
        clientClass.orNull?.let { arguments.add("-Daccounts.clientClass=" + it.absolutePath) }
        arguments
    })
    testLogging {
        events("passed", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

tasks.register<Zip>("sourceProjectZip") {
    group = "distribution"
    description = "Package the independently buildable Gradle project, including its wrapper"
    archiveFileName.set("accounts-agent-project.zip")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    into("accounts-agent") {
        from(layout.projectDirectory) {
            include("src/**", "gradle/wrapper/**", "*.gradle.kts", "gradle.properties",
                "gradlew", "gradlew.bat", "README.md", "LICENSE", ".gitignore")
            filesMatching("gradlew") { filePermissions { unix("rwxr-xr-x") } }
        }
    }
}
