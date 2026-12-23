plugins {
    id("pickleflow.library-conventions")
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

    testImplementation(libs.parsson)
    testImplementation(libs.json.schema.validator)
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
