import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
}

description = "End-to-end verification of pickleflow-starter-micronaut running .feature files directly via JUnit Platform."

dependencies {
    testImplementation(project(":pickleflow-starter-micronaut"))
    testImplementation(project(":pickleflow-it-fixture-sources"))
    testImplementation(project(":pickleflow-gherkin-dialect-es"))
    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
    testImplementation(project(":pickleflow-processor"))
    testAnnotationProcessor(project(":pickleflow-processor"))
    testAnnotationProcessor(libs.micronaut.inject.java)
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
