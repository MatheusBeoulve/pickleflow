import net.ltgt.gradle.errorprone.errorprone
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("pickleflow.java-conventions")
    alias(libs.plugins.intellij.platform)
}

group = "io.github.matheusbeoulve.pickleflow.editor"
description = "Pure IntelliJ Platform PSI support for Extended Gherkin."

pickleflow {
    // Legacy IntelliJ Platform public APIs that historically live in *.impl.* packages (not @ApiStatus.Internal).
    allowedThirdPartyImplTypes.addAll(
        "com.intellij.codeInsight.completion.impl.CamelHumpMatcher",
        "com.intellij.codeInsight.hints.declarative.impl.DeclarativeInlayHintsPassFactory",
        "com.intellij.codeInsight.template.impl.ConstantNode",
        "com.intellij.codeInsight.template.impl.Variable",
        "com.intellij.ide.structureView.impl.common.PsiTreeElementBase",
        "com.intellij.psi.impl.source.resolve.reference.ReferenceProvidersRegistry",
        "com.intellij.psi.impl.source.resolve.reference.impl.PsiMultiReference",
        "com.intellij.psi.impl.source.tree.LeafElement",
        "com.intellij.psi.impl.source.tree.LeafPsiElement"
    )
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
        testFramework(TestFrameworkType.Platform)
        pluginVerifier()
    }

    implementation(project(":pickleflow-gherkin-syntax"))
    implementation(project(":pickleflow-gherkin-model"))
    implementation(project(":pickleflow-gherkin-api"))
    implementation(project(":pickleflow-expression-api"))
    implementation(project(":pickleflow-gherkin-jvm"))
    implementation(libs.jakarta.json.api)
    runtimeOnly(libs.parsson)

    testImplementation(libs.junit4)
    testRuntimeOnly(libs.junit.vintage.engine)
}

tasks.withType<JavaCompile>().configureEach {
    // IntelliJ Platform APIs use JetBrains @NotNull/@Nullable rather than JSpecify @NullMarked.
    options.errorprone.disable("RequireExplicitNullMarking")
}

tasks.named<JavaCompile>("compileIntegrationTestJava").configure {
    options.compilerArgs.add("-Xlint:${pickleflow.testJavacLint.get()}")
    options.errorprone {
        disable("NullAway")
    }
}

// IntelliJ Platform's PathClassLoader test sandbox does not feed JaCoCo's offline test report meaningfully.
tasks.named("jacocoTestReport").configure {
    enabled = false
}

intellijPlatform {
    buildSearchableOptions = false
    pluginConfiguration {
        id = "io.pickleflow.gherkin"
        name = "Extended Gherkin (PickleFlow)"
        version = project.version.toString()
        description = "Pure IntelliJ Platform PSI support for Extended Gherkin: syntax highlighting, diagnostics, quick fixes, completions, hover documentation, formatting, folding, structure view, and DocString injection."
        vendor {
            name = "PickleFlow"
            url = "https://github.com/MatheusBeoulve/pickleflow"
        }
        ideaVersion {
            sinceBuild = "243"
        }
    }
    // ./gradlew verifyPlugin checks the binary compatibility with these IDEs, which it downloads, so check leaves it out
    pluginVerification {
        ides {
            create(IntelliJPlatformType.IntellijIdeaCommunity, providers.gradleProperty("platformVersion"))
            create(IntelliJPlatformType.IntellijIdeaCommunity, providers.gradleProperty("verifierPlatformVersion"))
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
