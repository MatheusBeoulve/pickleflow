import net.ltgt.gradle.errorprone.errorprone
import org.gradle.api.GradleException
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("pickleflow.java-conventions")
    alias(libs.plugins.intellij.platform)
}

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
    implementation(project(":pickleflow-gherkin-dialect-classpath"))
    implementation(libs.jakarta.json.api)
    runtimeOnly(libs.parsson)

    testImplementation(libs.junit4)
    testRuntimeOnly(libs.junit.vintage.engine)
}

tasks.named<JavaCompile>("compileIntegrationTestJava").configure {
    options.compilerArgs.add("-Xlint:${pickleflow.testJavacLint.get()}")
    options.errorprone {
        disable("NullAway")
    }
}

// IntelliJ Platform's PathClassLoader defines the plugin's classes without a code source, which JaCoCo leaves out
// unless told to; the JDK's own classes are left out, as Gradle advises when it is.
tasks.withType<Test>().configureEach {
    extensions.configure<JacocoTaskExtension> {
        isIncludeNoLocationClasses = true
        excludes = listOf("jdk.internal.*")
    }
}

// Measured by both suites, the unit tests and the IDE integration tests, which the convention runs first.
val coverageReport = tasks.named<JacocoReport>("jacocoTestReport") {
    executionData.setFrom(fileTree(layout.buildDirectory.dir("jacoco")) { include("*.exec") })
}

registerNewCodeCoverage(
    project,
    coverageReport.map { it.reports.xml.outputLocation.get().asFile },
    sourceSets.named("main").map { it.allJava.srcDirs }
)

intellijPlatform {
    buildSearchableOptions = false
    // Nullness is JSpecify's, checked by NullAway as the code compiles: no run-time @NotNull assertions.
    instrumentCode = false
    pluginConfiguration {
        id = "io.github.pickleflow.gherkin"
        name = "PickleFlow: Gherkin"
        version = project.version.toString()
        description = """
            <p>
              Full IntelliJ Platform language support for <strong>Standard</strong> and
              <strong>Extended Gherkin</strong> (<code>.feature</code> files), built on the
              <a href="https://matheusbeoulve.github.io/pickleflow/">PickleFlow</a> Gherkin engine.
            </p>
            <p>
              Keep your existing Gherkin features unchanged, or opt into <code># extended: true</code>
              for typed <code>@Meta</code> tag schemas, strict tag validation, and rich IDE tooling.
            </p>
            <p><b>Editing &amp; Navigation</b></p>
            <ul>
              <li>Syntax highlighting and customizable color scheme (keywords, tags, attributes, tables, DocStrings, directives, outline parameters, and matched step arguments)</li>
              <li>Smart code completion, live templates, parameter info, spellchecking, brace matching, commenting, folding, breadcrumbs, Structure View, and a <b>New Extended Gherkin Feature</b> template</li>
              <li>Go to Symbol, Find Usages (including <code>Examples</code> columns), and inline Rename for Scenario Outline columns</li>
              <li>Built-in formatter, line indentation provider, and configurable code style settings</li>
              <li>Rich hover documentation, matched step argument highlighting, and parameter-name inlay hints (configurable under <b>Settings | Languages &amp; Frameworks | PickleFlow | Editor</b>)</li>
              <li>Native language injection in DocStrings (JSON, XML, HTML, YAML, SQL, JavaScript, TypeScript, Java, Markdown, and CSS, plus MIME/ID lookup for other installed languages)</li>
            </ul>
            <p><b>Inspections, Quick Fixes &amp; Refactorings</b></p>
            <ul>
              <li>Live syntax error highlighting plus 9 inspections covering undefined/unreachable/broken steps, definition and keyword mismatches, deprecated steps and tags, undeclared or invalid <code>@Meta</code> tags, invalid DocStrings, unknown outline parameters, and probable mistakes</li>
              <li>Configurable tag policy (<i>Off</i>, <i>Warning</i>, or <i>Error</i>), flag-tag allowance, and live sync from a <code>.properties</code> or <code>.json</code> configuration file</li>
              <li>7 intentions: format tables, insert table rows, convert Scenario to Outline, merge similar scenarios into an Outline, move steps to Background, inline Background, and rename outline columns</li>
            </ul>
            <p><b>Tag Queries &amp; Extensibility</b></p>
            <ul>
              <li>Dedicated <b>Tag Query</b> tool window for filtering scenarios with the PickleFlow query language (e.g., <code>@smoke and not @wip</code>, typed attribute comparisons, <code>is:outline</code>, <code>file:...</code>)</li>
              <li>Open extension points (<code>glueContributor</code>, <code>stepCreator</code>, <code>stepKindFixer</code>) used by companion plugins such as <i>PickleFlow: JVM</i></li>
            </ul>
            <p><b>Compatibility</b></p>
            <p>
              Requires IntelliJ Platform 2024.3 or later. Because this plugin claims <code>.feature</code> files,
              it is incompatible with JetBrains' bundled <i>Gherkin</i> plugin (only one can own <code>.feature</code> files).
            </p>
            <p><b>Documentation &amp; Links</b></p>
            <ul>
              <li><a href="https://matheusbeoulve.github.io/pickleflow/">PickleFlow Website &amp; Live Playground</a></li>
              <li><a href="https://matheusbeoulve.github.io/pickleflow/extended-gherkin.html">Extended Gherkin Specification</a></li>
              <li><a href="https://matheusbeoulve.github.io/pickleflow/cucumber-migration.html">Migrating from Cucumber-JVM</a></li>
              <li><a href="https://github.com/MatheusBeoulve/pickleflow">Source Code on GitHub</a> · <a href="https://github.com/MatheusBeoulve/pickleflow/issues">Issue Tracker</a></li>
            </ul>
        """.trimIndent()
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
    signing {
        certificateChain = providers.environmentVariable("JETBRAINS_CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("JETBRAINS_PRIVATE_KEY")
        password = providers.environmentVariable("JETBRAINS_PRIVATE_KEY_PASSWORD")
    }
    publishing {
        token = providers.environmentVariable("JETBRAINS_PUBLISH_TOKEN")
        channels = listOf("default")
    }
}

tasks.named("publishPlugin").configure {
    doFirst {
        val ver = project.version.toString()
        if (ver.endsWith("-SNAPSHOT", ignoreCase = true)) {
            throw GradleException(
                "Refusing to publish SNAPSHOT IntelliJ plugin version '$ver' to JetBrains Marketplace."
            )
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
