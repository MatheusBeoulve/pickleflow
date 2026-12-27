plugins {
    id("pickleflow.library-conventions")
}

description = "Cucumber-java compatibility: the runtime adapters Cucumber glue runs through, with the Cucumber glue dialect."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-compat-cucumber-glue"))
    implementation(project(":pickleflow-gherkin-model"))
    implementation(project(":pickleflow-platform-api"))

    compileOnly(platform(libs.cucumber.bom))
    compileOnly(libs.cucumber.java)
    compileOnly(libs.cucumber.spring)
    compileOnly(libs.spring.test)
    compileOnly(libs.spring.context)
    compileOnly(libs.apiguardian.api)

    testImplementation(platform(libs.cucumber.bom))
    testImplementation(libs.cucumber.java)
    testImplementation(libs.cucumber.spring)
    testImplementation(libs.cucumber.guice)
    testImplementation(libs.guice)
    testImplementation(libs.spring.test)
    testImplementation(libs.spring.context)
    testImplementation(project(":pickleflow-indexer"))
    testImplementation(libs.jandex)
    testImplementation(project(":pickleflow-platform-runtime"))
    testImplementation(project(":pickleflow-gherkin"))
    testImplementation(project(":pickleflow-gherkin-tags"))
    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
    testImplementation(project(":pickleflow-glue-annotation-api"))
    testImplementation(project(":pickleflow-injection-api"))
    testImplementation(testFixtures(project(":pickleflow-injection-api")))
}

tasks.test {
    modularity.inferModulePath.set(false)
}
