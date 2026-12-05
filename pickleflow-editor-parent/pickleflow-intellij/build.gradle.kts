import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.tasks.PrepareSandboxTask

plugins {
    java
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "io.pickleflow.editor"
version = "0.1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(21)
}

sourceSets {
    create("integrationTest") {
        compileClasspath += sourceSets.main.get().output + configurations.testCompileClasspath.get()
        runtimeClasspath += sourceSets.main.get().output + configurations.testRuntimeClasspath.get()
    }
}

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        intellijIdeaCommunity(providers.gradleProperty("platformVersion"))
        bundledPlugin("com.intellij.java")
        plugin("com.redhat.devtools.lsp4ij", providers.gradleProperty("lsp4ijVersion").get())
        testFramework(TestFrameworkType.Platform)
    }

    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    testImplementation("org.assertj:assertj-core:3.25.3")
    testImplementation("junit:junit:4.13.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.10.2")
    testRuntimeOnly("org.junit.vintage:junit-vintage-engine:5.10.2")
}

intellijPlatform {
    buildSearchableOptions = false
    pluginConfiguration {
        id = "io.pickleflow.intellij"
        name = "PickleFlow"
        version = project.version.toString()
        description = "Extended Gherkin language support powered by the PickleFlow Language Server and LSP4IJ."
        vendor {
            name = "PickleFlow"
            url = "https://github.com/pickleflow/pickleflow"
        }
        ideaVersion {
            sinceBuild = "243"
        }
    }
}

tasks.withType<PrepareSandboxTask>().configureEach {
    from(layout.projectDirectory.dir("../pickleflow-lsp-dist/target")) {
        include("pickleflow-lsp-dist-*.jar")
        exclude("*-sources.jar", "*-javadoc.jar", "original-*.jar")
        rename { "pickleflow-lsp-server.jar" }
        into(pluginName.map { "$it/server" })
    }
}

tasks.test {
    useJUnitPlatform()
}

intellijPlatformTesting.testIde.register("integrationTest") {
    task {
        val integrationTestSourceSet = sourceSets.getByName("integrationTest")
        testClassesDirs = integrationTestSourceSet.output.classesDirs
        classpath += integrationTestSourceSet.runtimeClasspath
        useJUnitPlatform()
    }
}
