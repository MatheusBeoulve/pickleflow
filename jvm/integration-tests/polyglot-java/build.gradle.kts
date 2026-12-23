import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.java-conventions")
    id("pickleflow.index")
}

description = "A Java acceptance-test module as a team would write it: support code and tags in src/main (not " +
    "indexed as a library), glue in src/test, the bookstore testkit's steps and tags, features in three languages."

pickleflowIndex {
    verifyJunitXmlReport.set(true)
}

dependencies {
    implementation(project(":pickleflow-glue-annotation-api"))
    implementation(project(":pickleflow-indexer-api"))
    implementation(project(":pickleflow-platform-api"))

    testImplementation(project(":pickleflow-bookstore-testkit-it"))
    testImplementation(project(":pickleflow-starter-standalone-junit5"))
    testImplementation(project(":pickleflow-gherkin-dialect-es"))
    testImplementation(project(":pickleflow-gherkin-dialect-pt"))
}

tasks.named<JavaCompile>("compileTestJava") {
    options.errorprone.enabled.set(false)
}

tasks.test {
    // The testkit ships an example feature in its jar: it documents the steps, and must never run here.
    val report = layout.buildDirectory.file("test-results/pickleflow/TEST-pickleflow.xml")
    doLast {
        val xml = report.get().asFile.readText()
        check("Buying a book" !in xml) { "The testkit's example feature ran:\n$xml" }
        check("Reviewing books" in xml && "Comprar en la librería" in xml) { "Features are missing:\n$xml" }
    }
}
