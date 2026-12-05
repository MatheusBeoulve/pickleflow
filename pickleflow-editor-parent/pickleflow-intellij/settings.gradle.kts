plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "pickleflow-intellij"
include("pickleflow-intellij-gherkin", "pickleflow-intellij-java")
