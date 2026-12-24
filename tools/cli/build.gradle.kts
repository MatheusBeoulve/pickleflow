import java.util.concurrent.TimeUnit

plugins {
    id("pickleflow.library-conventions")
    application
}

description = "PickleFlow platform CLI and MCP server for live vocabulary indexing, feature validation, querying, and formatting."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-exports")
}

dependencies {
    implementation(project(":pickleflow-gherkin"))
    implementation(project(":pickleflow-interchange"))
    implementation(project(":pickleflow-gherkin-interchange"))
    implementation(libs.picocli)
    implementation(platform(libs.mcp.bom))
    implementation(libs.mcp.sdk)
    implementation(libs.jakarta.json.api)
    runtimeOnly(libs.parsson)
    // The MCP SDK logs through SLF4J; slf4j-simple writes to stderr, leaving stdout to the MCP protocol
    runtimeOnly(platform(libs.slf4j.bom))
    runtimeOnly(libs.slf4j.simple)

    testImplementation(libs.parsson)
    testImplementation(libs.json.schema.validator)
}

// The installable command line: bin/pickleflow (and pickleflow.bat) over lib/, zipped for each release
application {
    applicationName = "pickleflow"
    mainClass = "io.github.pickleflow.cli.PickleFlowCli"
}

distributions {
    main {
        distributionBaseName = "pickleflow-cli"
    }
}

// Runs the installed launcher as an MCP client would: an initialize request on stdin, its answer on stdout
val verifyInstalledMcpServer = tasks.register("verifyInstalledMcpServer") {
    description = "Starts the MCP server through the installed bin/pickleflow and checks it answers an initialize request."
    group = "verification"
    dependsOn(tasks.installDist)
    onlyIf("the launcher under test is the POSIX script") { !System.getProperty("os.name").startsWith("Windows") }
    val launcher = layout.buildDirectory.file("install/pickleflow-cli/bin/pickleflow")
    val workspace = layout.buildDirectory.dir("verify-install-workspace")
    doLast {
        val root = workspace.get().asFile.apply { mkdirs() }
        val server = ProcessBuilder(launcher.get().asFile.path, "-C", root.path, "mcp", "--no-watch")
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        try {
            server.outputStream.bufferedWriter().apply {
                write("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18",""" +
                    """"capabilities":{},"clientInfo":{"name":"verify-install","version":"1"}}}""")
                newLine()
                flush()
            }
            val answer = server.inputStream.bufferedReader().readLine().orEmpty()
            check(answer.contains("\"serverInfo\":{\"name\":\"pickleflow\"")) {
                "bin/pickleflow mcp did not answer the initialize request; it wrote: $answer"
            }
        } finally {
            server.outputStream.close()
            if (!server.waitFor(30, TimeUnit.SECONDS)) {
                server.destroyForcibly()
                throw GradleException("bin/pickleflow mcp did not stop when its input closed")
            }
        }
    }
}

tasks.check {
    dependsOn(verifyInstalledMcpServer)
}

tasks.jar {
    manifest {
        attributes("Main-Class" to "io.github.pickleflow.cli.PickleFlowCli")
    }
}

tasks.processResources {
    val version = project.version.toString()
    inputs.property("pickleflowVersion", version)
    filesMatching("io/github/pickleflow/cli/pickleflow-version.properties") {
        expand("version" to version)
    }
}

tasks.test {
    modularity.inferModulePath.set(false)
}
