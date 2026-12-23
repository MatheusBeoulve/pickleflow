import org.gradle.api.GradleException
import org.gradle.api.provider.Provider

plugins {
    `java-platform`
    `maven-publish`
    signing
}

group = "io.github.matheusbeoulve.pickleflow"
version = providers.gradleProperty("version").getOrElse("0.1.0-SNAPSHOT")
description = "Bill of Materials (BOM) for PickleFlow libraries and starters."

// Every published module settings.gradle.kts declares, but this BOM itself.
@Suppress("UNCHECKED_CAST")
val publishedProjects: List<String> = extra["pickleflow.publishedModules"] as List<String>

dependencies {
    constraints {
        publishedProjects.filter { it != project.path }.forEach { api(project(it)) }
    }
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
        register<MavenPublication>("mavenJavaPlatform") {
            from(components["javaPlatform"])
            pom {
                name.set(project.name)
                description.set(provider { project.description ?: "Bill of Materials (BOM) for PickleFlow." })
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
    sign(publishing.publications["mavenJavaPlatform"])
}

tasks.matching {
    it.name == "publishAllPublicationsToReleaseStagingRepository" ||
        it.name == "publishMavenJavaPlatformPublicationToReleaseStagingRepository"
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
