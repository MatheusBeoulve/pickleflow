plugins {
    id("pickleflow.library-conventions")
}

description = "Polyglot JVM bytecode indexer and generator using Jandex and ASM: works across Java, Kotlin, Groovy, and Scala without annotation processing."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic")
}

val glueContractClasses: Configuration = configurations.create("glueContractClasses") {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    api(project(":pickleflow-gherkin-model"))
    api(project(":pickleflow-platform-api"))
    api(project(":pickleflow-interchange"))
    api(project(":pickleflow-indexer-api"))
    api(project(":pickleflow-glue-model-api"))

    implementation(project(":pickleflow-glue-rules"))

    implementation(project(":pickleflow-gherkin"))
    implementation(project(":pickleflow-gherkin-interchange"))
    implementation(project(":pickleflow-gherkin-tags"))
    implementation(project(":pickleflow-gherkin-dialect-classpath"))
    implementation(project(":pickleflow-platform-tree"))
    implementation(project(":pickleflow-injection-api"))
    implementation(libs.jandex)
    implementation(libs.asm)

    // the tests run what the indexer generates
    testImplementation(project(":pickleflow-platform-runtime"))
    testImplementation(project(":pickleflow-glue-annotation-api"))
    testImplementation(project(":pickleflow-gherkin-dialect-es"))
    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
    testImplementation(libs.jakarta.json.api)
    testImplementation(libs.json.schema.validator)
    testRuntimeOnly(libs.parsson)

    // The glue contract: the indexer reads each case's compiled glue as every other host reads it
    testImplementation(project(":pickleflow-glue-tck"))
    testImplementation(project(":pickleflow-compat-cucumber-glue"))
    testImplementation(project(":pickleflow-annotation-api"))
    testImplementation(platform(libs.cucumber.bom))
    testImplementation(libs.cucumber.java)
    testImplementation(libs.groovy)
    glueContractClasses(project(path = ":pickleflow-glue-tck", configuration = "fixtureClasses"))
}

tasks.test {
    modularity.inferModulePath.set(false)
    val classes = glueContractClasses
    inputs.files(classes).withPropertyName("glueContractClasses")
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-Dpickleflow.glue.tck.classes=" + classes.files.joinToString(File.pathSeparator))
    })
    // -Ppickleflow.glue.tck.update=<the kit's src/main/resources> writes what the indexer reads as the contract
    providers.gradleProperty("pickleflow.glue.tck.update").orNull?.let { systemProperty("pickleflow.glue.tck.update", it) }
}
