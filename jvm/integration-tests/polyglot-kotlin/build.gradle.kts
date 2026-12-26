import net.ltgt.gradle.errorprone.errorprone
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("pickleflow.java-conventions")
    alias(libs.plugins.kotlin.jvm)
    id("pickleflow.index")
}

description = "Kotlin glue for the bookstore's gift cards, on top of the bookstore testkit: indexed from bytecode, no kapt."

pickleflowIndex {
    verifyJunitXmlReport.set(true)
}

dependencies {
    testImplementation(project(":pickleflow-bookstore-testkit-it"))
    testImplementation(project(":pickleflow-starter-standalone-junit5"))
    testImplementation(project(":pickleflow-gherkin-dialect-es"))
    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
    testImplementation(kotlin("test"))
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
