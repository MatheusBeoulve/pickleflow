plugins {
    `java-platform`
    `maven-publish`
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
        api(project(":pickleflow-runtime"))

        // Processor
        api(project(":pickleflow-processor-api"))
        api(project(":pickleflow-processor"))
        api(project(":pickleflow-processor-cucumber"))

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

        // Expression
        api(project(":pickleflow-expression-api"))
        api(project(":pickleflow-expression-spel"))
        api(project(":pickleflow-expression-cel"))

        // Injection
        api(project(":pickleflow-injection-api"))
        api(project(":pickleflow-injection-guice"))
        api(project(":pickleflow-injection-spring"))

        // Reporting
        api(project(":pickleflow-reporting-api"))
        api(project(":pickleflow-reporting-console"))
        api(project(":pickleflow-reporting-junit-xml"))

        // Runners
        api(project(":pickleflow-runner-core"))
        api(project(":pickleflow-runner-junit-platform"))

        // Starters
        api(project(":pickleflow-starter-standalone"))
        api(project(":pickleflow-starter-spring-boot"))
    }
}

publishing {
    repositories {
        maven {
            name = "consumerRepo"
            url = uri(rootProject.layout.buildDirectory.dir("consumer-m2"))
        }
    }
    publications {
        register<MavenPublication>("mavenJavaPlatform") {
            from(components["javaPlatform"])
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
