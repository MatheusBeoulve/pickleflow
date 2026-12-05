import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType

plugins {
    id("org.jetbrains.intellij.platform") version "2.20.1" apply false
}

val mavenRoot = rootDir.resolve("../..")

fun builtModuleJar(relativeTargetDir: String): FileCollection = files(
    fileTree(mavenRoot.resolve(relativeTargetDir)) {
        include("*.jar")
        exclude("*-sources.jar", "*-javadoc.jar", "original-*.jar")
    }
)

extra["pickleflowGherkinJars"] = files(
    builtModuleJar("pickleflow-gherkin-parent/pickleflow-gherkin-syntax/target"),
    builtModuleJar("pickleflow-gherkin-parent/pickleflow-gherkin-model/target"),
    builtModuleJar("pickleflow-gherkin-parent/pickleflow-gherkin-api/target"),
    builtModuleJar("pickleflow-expression-api/target")
)

extra["pickleflowAnnotationJars"] = files(
    builtModuleJar("pickleflow-annotation-api/target"),
    builtModuleJar("pickleflow-glue-annotation-api/target")
)

subprojects {
    apply(plugin = "java")

    group = "io.pickleflow.editor"
    version = "0.1.0-SNAPSHOT"

    configure<JavaPluginExtension> {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(21))
        }
    }

    tasks.withType<JavaCompile>().configureEach {
        options.release.set(21)
    }

    repositories {
        mavenCentral()
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
    }
}
