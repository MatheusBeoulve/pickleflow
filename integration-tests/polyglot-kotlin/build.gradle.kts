import net.ltgt.gradle.errorprone.errorprone
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("pickleflow.java-conventions")
    alias(libs.plugins.kotlin.jvm)
    id("pickleflow.index")
}

description = "Polyglot Jandex+ASM indexer integration tests for Kotlin (no kapt, no annotationProcessor)."

pickleflowIndex {
    verifyJunitXmlReport.set(true)
}

dependencies {
    testImplementation(project(":pickleflow-starter-standalone"))
    testImplementation(project(":pickleflow-gherkin-dialect-es"))
    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
        freeCompilerArgs.add("-java-parameters")
    }
}

tasks.named<JavaCompile>("compileTestJava") {
    options.errorprone.enabled.set(false)
}
