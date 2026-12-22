import net.ltgt.gradle.errorprone.errorprone
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("pickleflow.java-conventions")
    alias(libs.plugins.kotlin.jvm)
    groovy
    id("pickleflow.index")
}

description = "Polyglot mixed Java + Kotlin + Groovy + cross-module Jandex library glue integration tests."

pickleflowIndex {
    verifyJunitXmlReport.set(true)
}

dependencies {
    testImplementation(libs.groovy)
    testImplementation(project(":pickleflow-polyglot-java-it"))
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

tasks.named<GroovyCompile>("compileTestGroovy") {
    groovyOptions.encoding = "UTF-8"
    options.compilerArgs.add("-parameters")
    classpath += files(tasks.named("compileTestKotlin"))
}

tasks.named<JavaCompile>("compileTestJava") {
    options.compilerArgs.add("-parameters")
    options.errorprone.enabled.set(false)
}
