plugins {
    id("pickleflow.library-conventions")
}

description = "cucumber-guice compatibility: every scenario's glue from the injector an InjectorSource gives, and " +
    "@ScenarioScoped kept to PickleFlow's scenario."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic,-exports")
}

dependencies {
    api(project(":pickleflow-compat-cucumber-runtime"))
    api(project(":pickleflow-injection-guice"))
    api(libs.cucumber.guice)
    implementation(project(":pickleflow-platform-api"))

    testImplementation(project(":pickleflow-platform-runtime"))
    testImplementation(project(":pickleflow-platform-tck"))
}

tasks.test {
    modularity.inferModulePath.set(false)
}
