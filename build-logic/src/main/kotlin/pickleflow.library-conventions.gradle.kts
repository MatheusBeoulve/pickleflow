import org.gradle.accessors.dm.LibrariesForLibs
import org.gradle.api.artifacts.ExternalModuleDependency
import org.gradle.api.artifacts.ProjectDependency
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.external.javadoc.StandardJavadocDocletOptions

plugins {
    id("pickleflow.java-conventions")
    `java-library`
    `maven-publish`
}

val libs = the<LibrariesForLibs>()

dependencies {
    api(libs.jspecify)
}

java {
    withSourcesJar()
    withJavadocJar()
}

tasks.withType<Javadoc>().configureEach {
    isFailOnError = true
    (options as StandardJavadocDocletOptions).apply {
        encoding = "UTF-8"
        addStringOption("Xdoclint:all,-missing", "-quiet")
        addBooleanOption("Xwerror", true)
    }
}

val mainDependencyConfigs: List<String> = listOf(
    "api",
    "implementation",
    "compileOnly",
    "compileOnlyApi",
    "runtimeOnly"
)
val mainExternalConfigs: List<String> = mainDependencyConfigs + "annotationProcessor"
val testDependencyConfigs: List<String> = listOf(
    "testImplementation",
    "testCompileOnly",
    "testRuntimeOnly"
)

val rootDirPath = rootProject.projectDir
val projectRelativeDir: String = project.projectDir.relativeTo(rootDirPath).invariantSeparatorsPath

val verifyModuleBoundaries = tasks.register<VerifyModuleBoundariesTask>("verifyModuleBoundaries") {
    group = "verification"
    description = "Verifies module layer boundaries and dependency directions."
    projectPath.set(project.path)
    relativeDir.set(projectRelativeDir)
    moduleInfoFiles.from(project.fileTree("src/main/java") { include("module-info.java") })
    metaInfServicesFiles.from(project.fileTree("src/main/resources/META-INF/services"))
}

afterEvaluate {
    val resolvedMainProjectDeps = mainDependencyConfigs.associateWith { configName ->
        configurations.findByName(configName)
            ?.dependencies
            ?.withType(ProjectDependency::class.java)
            ?.map { project.project(it.path).projectDir.relativeTo(rootDirPath).invariantSeparatorsPath }
            ?: emptyList()
    }
    val resolvedMainExternalDeps = mainExternalConfigs.associateWith { configName ->
        configurations.findByName(configName)
            ?.dependencies
            ?.withType(ExternalModuleDependency::class.java)
            ?.mapNotNull { dep -> dep.group?.let { "$it:${dep.name}" } }
            ?: emptyList()
    }
    val resolvedTestProjectDeps = testDependencyConfigs.associateWith { configName ->
        configurations.findByName(configName)
            ?.dependencies
            ?.withType(ProjectDependency::class.java)
            ?.map { project.project(it.path).projectDir.relativeTo(rootDirPath).invariantSeparatorsPath }
            ?: emptyList()
    }
    verifyModuleBoundaries.configure {
        mainProjectDeps.set(resolvedMainProjectDeps)
        mainExternalDeps.set(resolvedMainExternalDeps)
        testProjectDeps.set(resolvedTestProjectDeps)
    }
}

tasks.named("check") {
    dependsOn(tasks.named("javadoc"), verifyModuleBoundaries)
}

publishing {
    repositories {
        maven {
            name = "consumerRepo"
            url = uri(rootProject.layout.buildDirectory.dir("consumer-m2"))
        }
    }
    publications {
        register<MavenPublication>("mavenJava") {
            from(components["java"])
            pom {
                url.set("https://github.com/MatheusBeoulve/pickleflow")
                licenses {
                    license {
                        name.set("Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                    }
                }
                scm {
                    url.set("https://github.com/MatheusBeoulve/pickleflow")
                    connection.set("scm:git:https://github.com/MatheusBeoulve/pickleflow.git")
                    developerConnection.set("scm:git:ssh://git@github.com/MatheusBeoulve/pickleflow.git")
                }
            }
        }
    }
}
