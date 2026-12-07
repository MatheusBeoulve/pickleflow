import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("org.jetbrains.intellij.platform")
}

val pickleflowGherkinJars = rootProject.extra["pickleflowGherkinJars"] as FileCollection
val pickleflowAnnotationJars = rootProject.extra["pickleflowAnnotationJars"] as FileCollection
val pickleflowItApiJars = rootProject.extra["pickleflowItApiJars"] as FileCollection
val pickleflowDialectDataJars = rootProject.extra["pickleflowDialectDataJars"] as FileCollection
val pickleflowItFixturesDir = rootProject.extra["pickleflowItFixturesDir"] as File
val pickleflowExecutionItDir = rootProject.extra["pickleflowExecutionItDir"] as File

sourceSets {
    create("integrationTest") {
        resources.srcDir(pickleflowItFixturesDir)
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
        localPlugin(project(":pickleflow-intellij-gherkin"))
        testFramework(TestFrameworkType.Platform)
        testFramework(TestFrameworkType.Plugin.Java)
    }

    compileOnly(pickleflowGherkinJars)
    implementation(pickleflowAnnotationJars)
    implementation("org.jspecify:jspecify:1.0.1")

    testImplementation(pickleflowGherkinJars)
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    testImplementation("org.assertj:assertj-core:3.25.3")
    testImplementation("junit:junit:4.13.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.10.2")
    testRuntimeOnly("org.junit.vintage:junit-vintage-engine:5.10.2")
}

intellijPlatform {
    buildSearchableOptions = false
    pluginConfiguration {
        id = "io.pickleflow.intellij.java"
        name = "PickleFlow for Java"
        version = project.version.toString()
        description = "Live IntelliJ Java PSI integration for Extended Gherkin: discovers uncompiled @Meta tags, @Step/@Given/@When/@Then definitions, @ParameterType, @DataTableType, @DocStringType, and provides Go to Definition."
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
        systemProperty(
            "pickleflow.api.jars",
            (pickleflowGherkinJars + pickleflowAnnotationJars + pickleflowItApiJars + pickleflowDialectDataJars)
                .files.joinToString(File.pathSeparator) { it.absolutePath }
        )
        systemProperty("pickleflow.execution.it.dir", pickleflowExecutionItDir.absolutePath)
        useJUnitPlatform()
    }
}
