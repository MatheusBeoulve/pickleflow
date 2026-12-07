import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("org.jetbrains.intellij.platform")
}

val pickleflowGherkinJars = rootProject.extra["pickleflowGherkinJars"] as FileCollection
val pickleflowDialectJars = rootProject.extra["pickleflowDialectJars"] as FileCollection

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
        testFramework(TestFrameworkType.Platform)
    }

    implementation(pickleflowGherkinJars)
    implementation(pickleflowDialectJars)
    implementation("jakarta.json:jakarta.json-api:2.1.3")
    runtimeOnly("org.eclipse.parsson:parsson:1.1.7")
    implementation("org.jspecify:jspecify:1.0.1")

    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    testImplementation("org.assertj:assertj-core:3.25.3")
    testImplementation("junit:junit:4.13.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.10.2")
    testRuntimeOnly("org.junit.vintage:junit-vintage-engine:5.10.2")
}

intellijPlatform {
    buildSearchableOptions = false
    pluginConfiguration {
        id = "io.pickleflow.intellij.gherkin"
        name = "Extended Gherkin (PickleFlow)"
        version = project.version.toString()
        description = "Pure IntelliJ Platform PSI support for Extended Gherkin: syntax highlighting, diagnostics, quick fixes, completions, hover documentation, formatting, folding, structure view, and DocString injection."
        vendor {
            name = "PickleFlow"
            url = "https://github.com/pickleflow/pickleflow"
        }
        ideaVersion {
            sinceBuild = "243"
        }
    }
}

intellijPlatformTesting.testIde.register("integrationTest") {
    task {
        val integrationTestSourceSet = sourceSets.getByName("integrationTest")
        testClassesDirs = integrationTestSourceSet.output.classesDirs
        classpath += integrationTestSourceSet.runtimeClasspath
        useJUnitPlatform()
    }
}
