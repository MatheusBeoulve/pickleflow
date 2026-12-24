import org.gradle.accessors.dm.LibrariesForLibs
import org.gradle.api.publish.maven.MavenPublication

plugins {
    id("pickleflow.java-conventions")
    `java-library`
    id("pickleflow.publishing-conventions")
}

val libs = the<LibrariesForLibs>()

dependencies {
    api(libs.jspecify)
}

publishing {
    publications {
        register<MavenPublication>("mavenJava") {
            from(components["java"])
        }
    }
}
