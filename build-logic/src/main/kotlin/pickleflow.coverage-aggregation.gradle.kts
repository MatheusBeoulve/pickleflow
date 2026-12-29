@file:Suppress("UnstableApiUsage") // @Incubating Gradle DSL API

import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.testing.Test
import org.gradle.testing.jacoco.plugins.JacocoCoverageReport
import org.gradle.testing.jacoco.tasks.JacocoReport

// The root build's coverage: one report of the published modules, measured by every test the build runs, and the
// gate on the code a change adds or edits.

plugins {
    `jacoco-report-aggregation`
}

// The published modules and every module's layer, as settings.gradle.kts declares them.
@Suppress("UNCHECKED_CAST")
val publishedProjects: List<String> =
    (extra["pickleflow.publishedModules"] as List<String>).filter { it != ":pickleflow-bom" }

@Suppress("UNCHECKED_CAST")
val moduleLayers: Map<String, String> = extra["pickleflow.moduleLayers"] as Map<String, String>

// The IntelliJ plugins run in their own CI job, each measured by its own report: see their build files.
val intellijPlugins = setOf(":pickleflow-intellij-gherkin", ":pickleflow-intellij-java")

dependencies {
    publishedProjects.forEach { jacocoAggregation(project(it)) }
}

reporting {
    reports {
        register<JacocoCoverageReport>("testCodeCoverageReport") {
            testSuiteName.set("test")
        }
    }
}

// Integration test modules, and test tasks other than `test`, run the published modules too: their runs count.
val coverageReport = tasks.named<JacocoReport>("testCodeCoverageReport") {
    (moduleLayers.keys - intellijPlugins).map { project(it) }.forEach { module ->
        module.plugins.withId("jacoco") {
            val tests = module.tasks.withType<Test>()
            executionData(tests)
            dependsOn(tests)
        }
    }
}

registerNewCodeCoverage(
    project,
    coverageReport.map { it.reports.xml.outputLocation.get().asFile },
    provider {
        publishedProjects.mapNotNull { path ->
            project(path).extensions.findByType<SourceSetContainer>()?.findByName("main")?.allJava?.srcDirs
        }
    }
)

tasks.named("check") {
    dependsOn(coverageReport)
}
