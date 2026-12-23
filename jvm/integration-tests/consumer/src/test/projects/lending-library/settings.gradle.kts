pluginManagement {
    repositories {
        maven { url = uri("@pickleflow.repo@") }
        gradlePluginPortal()
        mavenCentral()
    }
    plugins {
        id("io.github.pickleflow") version "@pickleflow.version@"
    }
}

dependencyResolutionManagement {
    repositories {
        maven { url = uri("@pickleflow.repo@") }
        mavenCentral()
    }
}

rootProject.name = "lending-library"

include("loans", "loans-testkit", "acceptance-tests")
