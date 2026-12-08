import org.gradle.accessors.dm.LibrariesForLibs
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

tasks.named("check") {
    dependsOn(tasks.named("javadoc"))
}

publishing {
    publications {
        register<MavenPublication>("mavenJava") {
            from(components["java"])
            pom {
                url.set("https://github.com/pickleflow/pickleflow")
                licenses {
                    license {
                        name.set("Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                    }
                }
            }
        }
    }
}
