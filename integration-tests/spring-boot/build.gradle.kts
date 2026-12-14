import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
}

group = "io.github.matheusbeoulve.pickleflow.it"
description = "End-to-end verification of pickleflow-starter-spring-boot running .feature files directly via JUnit Platform."

dependencies {
    testImplementation(project(":pickleflow-starter-spring-boot"))
    testImplementation(project(":pickleflow-it-fixture-sources"))
    testImplementation(project(":pickleflow-gherkin-dialect-es"))
    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
    testImplementation(project(":pickleflow-processor"))
    testAnnotationProcessor(project(":pickleflow-processor"))
}

tasks.named<JavaCompile>("compileTestJava") {
    options.errorprone.enabled.set(false)
}

tasks.test {
    modularity.inferModulePath.set(false)
    val reportFile = layout.buildDirectory.file("test-results/pickleflow/TEST-pickleflow.xml")
    doFirst {
        reportFile.get().asFile.delete()
    }
    doLast {
        val file = reportFile.get().asFile
        check(file.isFile && file.length() > 0L) {
            "Expected PickleFlow JUnit XML report at ${file.absolutePath}"
        }
        val xml = file.readText()
        check(xml.contains("<testsuite") && xml.contains("<testcase") && xml.contains("failures=\"0\"")) {
            "Unexpected JUnit XML report contents:\n$xml"
        }
    }
}
