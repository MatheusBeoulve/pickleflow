import net.ltgt.gradle.errorprone.errorprone

plugins {
    id("pickleflow.library-conventions")
}

description = "Maven plugin running PickleFlow's polyglot Jandex+ASM bytecode indexer (Java, Kotlin, Groovy, Scala) with zero annotation processing or kapt."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic")
}

tasks.withType<JavaCompile>().configureEach {
    options.errorprone {
        disable("FieldCanBeFinal")
    }
}

dependencies {
    implementation(project(":pickleflow-indexer"))
    compileOnly(libs.maven.plugin.api)
    compileOnly(libs.maven.core)
    compileOnly(libs.maven.plugin.annotations)

    // the goals run on a MavenProject of their own, their parameters set as Maven injects them
    testImplementation(libs.maven.plugin.api)
    testImplementation(libs.maven.core)
    testCompileOnly(libs.maven.plugin.annotations)
}

tasks.named<ProcessResources>("processResources") {
    val pluginVersion = project.version.toString()
    inputs.property("pluginVersion", pluginVersion)
    filesMatching("META-INF/maven/plugin.xml") {
        filter { line -> line.replace("0.1.0-SNAPSHOT", pluginVersion) }
    }
}

tasks.named<Jar>("jar") {
    manifest {
        attributes("Implementation-Version" to project.version.toString())
    }
}

publishing {
    publications.named<MavenPublication>("mavenJava") {
        pom {
            packaging = "maven-plugin"
        }
    }
}
