import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
    id("pickleflow.index")
}

description = "The JVM's run of the conformance kit: its glue in Java, each run case run through the runner core and the JUnit 5 and TestNG runners, and each validation case checked by its Gherkin (never published)."

dependencies {
    testImplementation(project(":pickleflow-conformance"))
    testImplementation(project(":pickleflow-glue-annotation-api"))
    testImplementation(project(":pickleflow-gherkin-annotation-api"))
    testImplementation(project(":pickleflow-platform-api"))
    testImplementation(project(":pickleflow-runner"))
    testImplementation(project(":pickleflow-gherkin-syntax"))
    testImplementation(project(":pickleflow-injection-guice"))
    testImplementation(project(":pickleflow-platform-interchange"))
    testImplementation(project(":pickleflow-runner-junit5"))
    testImplementation(project(":pickleflow-runner-testng"))
    testImplementation(libs.junit.platform.testkit)
    // the object container the runners find, as a project using them gets it
    testRuntimeOnly(project(":pickleflow-starter-standalone"))
    testImplementation(libs.jakarta.json.api)
    testRuntimeOnly(libs.parsson)
    testRuntimeOnly(project(":pickleflow-gherkin-dialect-pt"))
}

// The cases' feature files, at the class path paths <case>/<file>, as every host reads them.
sourceSets.named("test") {
    resources.srcDir(rootProject.file("conformance/cases"))
}

// The runners' checks start the PickleFlow engine themselves, each case on its own: the build's test run leaves it out.
tasks.named<Test>("test").configure {
    useJUnitPlatform {
        excludeEngines("pickleflow")
    }
}

tasks.named<JavaCompile>("compileTestJava").configure {
    options.errorprone.enabled.set(false)
}
