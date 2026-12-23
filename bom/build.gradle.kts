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

dependencies {
    constraints {
        // Core
        api(project(":pickleflow-annotation-api"))
        api(project(":pickleflow-platform-api"))
        api(project(":pickleflow-glue-annotation-api"))
        api(project(":pickleflow-glue-model-api"))
        api(project(":pickleflow-glue-rules"))
        api(project(":pickleflow-runtime"))

        // Indexer & Build Plugins
        api(project(":pickleflow-indexer-api"))
        api(project(":pickleflow-indexer"))
        api(project(":pickleflow-gradle-plugin"))
        api(project(":pickleflow-maven-plugin"))
        api(project(":pickleflow-cucumber-dialect"))
        api(project(":pickleflow-cucumber"))

        // Gherkin toolkit & dialects
        api(project(":pickleflow-gherkin-model"))
        api(project(":pickleflow-gherkin-api"))
        api(project(":pickleflow-gherkin-syntax"))
        api(project(":pickleflow-gherkin"))
        api(project(":pickleflow-gherkin-jvm"))
        api(project(":pickleflow-gherkin-wasm"))
        api(project(":pickleflow-gherkin-dialect-es"))
        api(project(":pickleflow-gherkin-dialect-pt"))

        // Config
        api(project(":pickleflow-config-api"))
        api(project(":pickleflow-config-smallrye"))
        api(project(":pickleflow-config-spring"))
        api(project(":pickleflow-config-micronaut"))

        // Injection
        api(project(":pickleflow-injection-api"))
        api(project(":pickleflow-injection-guice"))
        api(project(":pickleflow-injection-spring"))
        api(project(":pickleflow-injection-micronaut"))

        // Reporting
        api(project(":pickleflow-reporting-api"))
        api(project(":pickleflow-reporting-console"))
        api(project(":pickleflow-reporting-junit-xml"))
        api(project(":pickleflow-reporting-results"))
        api(project(":pickleflow-reporting-teamcity"))
        api(project(":pickleflow-reporting-events"))

        // Runners
        api(project(":pickleflow-runner-core"))
        api(project(":pickleflow-runner-junit5"))
        api(project(":pickleflow-runner-testng"))

        // Starters
        api(project(":pickleflow-starter-standalone-core"))
        api(project(":pickleflow-starter-standalone"))
        api(project(":pickleflow-starter-standalone-testng"))
        api(project(":pickleflow-starter-spring-boot-core"))
        api(project(":pickleflow-starter-spring-boot"))
        api(project(":pickleflow-starter-spring-boot-testng"))
        api(project(":pickleflow-starter-spring-boot-test"))
        api(project(":pickleflow-starter-micronaut-core"))
        api(project(":pickleflow-starter-micronaut"))

        // Interchange
        api(project(":pickleflow-interchange"))

        // CLI
        api(project(":pickleflow-cli"))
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
