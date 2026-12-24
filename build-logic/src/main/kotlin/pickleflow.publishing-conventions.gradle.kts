import org.gradle.api.GradleException
import org.gradle.api.provider.Provider
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.external.javadoc.StandardJavadocDocletOptions

/*
 * What Maven Central asks of every publication a module makes, whoever registers it: sources and javadoc jars, the
 * POM's metadata, signatures, and no SNAPSHOT staged for release. Library modules register their one publication in
 * pickleflow.library-conventions; plugin modules let their plugin (java-gradle-plugin) register theirs.
 */
plugins {
    id("pickleflow.java-conventions")
    `maven-publish`
    signing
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

tasks.named("check") {
    dependsOn(tasks.named("javadoc"))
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
    publications.withType<MavenPublication>().configureEach {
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
    sign(publishing.publications)
}

tasks.matching { it.name.startsWith("publish") && it.name.endsWith("ToReleaseStagingRepository") }.configureEach {
    doFirst {
        val ver = project.version.toString()
        if (ver.endsWith("-SNAPSHOT", ignoreCase = true)) {
            throw GradleException(
                "Refusing to stage SNAPSHOT version '$ver' for Maven Central release. Pass a non-SNAPSHOT -Pversion=<x.y.z>."
            )
        }
    }
}
