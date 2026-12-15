import org.gradle.accessors.dm.LibrariesForLibs
import org.gradle.api.GradleException
import org.gradle.api.artifacts.ExternalModuleDependency
import org.gradle.api.artifacts.ProjectDependency
import org.gradle.api.provider.Provider
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.external.javadoc.StandardJavadocDocletOptions

plugins {
    id("pickleflow.java-conventions")
    `java-library`
    `maven-publish`
    signing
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
        maven {
            name = "releaseStaging"
            url = uri(rootProject.layout.buildDirectory.dir("release-staging"))
        }
    }
    publications {
        register<MavenPublication>("mavenJava") {
            from(components["java"])
            pom {
                name.set(project.name)
                description.set(provider { project.description ?: "PickleFlow module ${project.name}" })
                url.set("https://github.com/MatheusBeoulve/pickleflow")
                licenses {
                    license {
                        name.set("Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                    }
                }
                developers {
                    developer {
                        id.set("MatheusBeoulve")
                        name.set("Matheus Beoulve")
                        url.set("https://github.com/MatheusBeoulve")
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

val signingKey: Provider<String> = providers.gradleProperty("signingKey")
    .orElse(providers.environmentVariable("SIGNING_KEY"))
val signingPassword: Provider<String> = providers.gradleProperty("signingPassword")
    .orElse(providers.environmentVariable("SIGNING_PASSWORD"))
val requireSigning: Boolean = providers.gradleProperty("requireSigning")
    .map(String::toBoolean)
    .getOrElse(false)

signing {
    isRequired = requireSigning
    if (signingKey.isPresent && signingPassword.isPresent) {
        useInMemoryPgpKeys(signingKey.get(), signingPassword.get())
    }
    sign(publishing.publications["mavenJava"])
}

tasks.matching {
    it.name == "publishAllPublicationsToReleaseStagingRepository" ||
        it.name == "publishMavenJavaPublicationToReleaseStagingRepository"
}.configureEach {
    doFirst {
        val ver = project.version.toString()
        if (ver.endsWith("-SNAPSHOT", ignoreCase = true)) {
            throw GradleException(
                "Refusing to stage SNAPSHOT version '$ver' for Maven Central release. Pass a non-SNAPSHOT -Pversion=<x.y.z>."
            )
        }
    }
}
